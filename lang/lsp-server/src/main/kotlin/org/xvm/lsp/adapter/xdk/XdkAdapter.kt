package org.xvm.lsp.adapter.xdk

import org.eclipse.lsp4j.jsonrpc.ResponseErrorException
import org.eclipse.lsp4j.jsonrpc.messages.ResponseError
import org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode
import org.xvm.api.EmbeddingSupport
import org.xvm.api.ModuleSet
import org.xvm.api.ModuleSetBuild
import org.xvm.asm.ConstantPool
import org.xvm.asm.ErrorList
import org.xvm.asm.ErrorListener
import org.xvm.asm.LinkedRepository
import org.xvm.asm.ModuleRepository
import org.xvm.asm.ModuleStructure
import org.xvm.asm.MultiMethodStructure
import org.xvm.asm.constants.TypeInfo
import org.xvm.compiler.BuildRepository
import org.xvm.compiler.Parser
import org.xvm.compiler.Source
import org.xvm.compiler.Token
import org.xvm.compiler.ast.AstNode
import org.xvm.compiler.ast.TypeCompositionStatement
import org.xvm.lsp.adapter.AbstractAdapter
import org.xvm.lsp.adapter.AdapterCapability
import org.xvm.lsp.adapter.CallHierarchyIncomingCall
import org.xvm.lsp.adapter.CallHierarchyItem
import org.xvm.lsp.adapter.CallHierarchyOutgoingCall
import org.xvm.lsp.adapter.CodeAction
import org.xvm.lsp.adapter.CodeActionCompiles
import org.xvm.lsp.adapter.CodeActionTrigger
import org.xvm.lsp.adapter.CodeLens
import org.xvm.lsp.adapter.CodeLensCommand
import org.xvm.lsp.adapter.CompletionItem
import org.xvm.lsp.adapter.DocumentHighlight
import org.xvm.lsp.adapter.DocumentLink
import org.xvm.lsp.adapter.EditorConfig
import org.xvm.lsp.adapter.FoldingRange
import org.xvm.lsp.adapter.FormatterTags
import org.xvm.lsp.adapter.FormattingConfig
import org.xvm.lsp.adapter.FormattingOptions
import org.xvm.lsp.adapter.InlayHint
import org.xvm.lsp.adapter.InlineCompletionContext
import org.xvm.lsp.adapter.InlineValue
import org.xvm.lsp.adapter.LinkedEditingRanges
import org.xvm.lsp.adapter.Position
import org.xvm.lsp.adapter.PrepareRenameResult
import org.xvm.lsp.adapter.Range
import org.xvm.lsp.adapter.ReadOnlyDocument
import org.xvm.lsp.adapter.RenameOvertaken
import org.xvm.lsp.adapter.RenameRefused
import org.xvm.lsp.adapter.SelectionRange
import org.xvm.lsp.adapter.SemanticTokens
import org.xvm.lsp.adapter.SignatureHelp
import org.xvm.lsp.adapter.TextEdit
import org.xvm.lsp.adapter.TypeHierarchyItem
import org.xvm.lsp.adapter.WorkspaceEdit
import org.xvm.lsp.adapter.composeCancellable
import org.xvm.lsp.adapter.mapCancellable
import org.xvm.lsp.heap.HeapRoot
import org.xvm.lsp.model.CompilationResult
import org.xvm.lsp.model.Diagnostic
import org.xvm.lsp.model.Location
import org.xvm.lsp.model.SymbolInfo
import org.xvm.lsp.protocol.ServerOptions
import org.xvm.lsp.util.ExecutionTrace
import org.xvm.lsp.util.inSeconds
import org.xvm.lsp.util.snapshot
import org.xvm.tool.ModuleInfo
import java.io.File
import java.io.IOException
import java.io.UncheckedIOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.IdentityHashMap
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Compiler diagnostics and semantic navigation for module source trees.
 *
 * A single worker serializes compilations sharing the embedding repository. Each module request
 * captures source membership and text, with open editor buffers taking precedence over disk. A
 * member edit replaces queued module work and cooperatively cancels the previous attempt. Only the
 * current attempt can install its document views, together as one module snapshot.
 *
 * Copied semantic facts support cross-file navigation and declared type hierarchy within a module.
 * Per-source AST roots supply outlines, folding and selection. The server supplies document
 * versions and publishes diagnostics after checking that the whole module request is still current.
 * The complete matching XDK library set is bundled; compilation does not start an interpreter.
 */
class XdkAdapter
    internal constructor(
        compileSource: (Source, ModuleRepository?, ErrorListener) -> EmbeddingSupport.Compilation,
        compileTree: (ModuleInfo, ModuleRepository?, ErrorListener) -> EmbeddingSupport.Compilation,
        analyzeCursor: (
            Source,
            ModuleInfo?,
            Long,
            ModuleRepository?,
            ErrorListener,
        ) -> EmbeddingSupport.PartialAnalysis,
        /**
         * Runs a submitted compile once the editing it debounces has paused, and returns what cancels it; null for the
         * adapter's own timer of [DEBOUNCE_MILLIS]. A test passes one that it releases itself, so that what the debounce
         * coalesces does not depend on the machine's speed.
         */
        debounce: ((Runnable) -> Future<*>)? = null,
        /**
         * Whether a member that opens with its file's text takes its module's finished compile rather than compiling
         * again ([adopted]); a test of the compile that such an open makes turns it off.
         */
        private val reusesCompileOnOpen: Boolean = true,
        /**
         * Compiles an embedded build's modules as one module set; the bundle's embedding's call unless a test passes
         * one that it holds or counts, as it does [compileTree] for an editor's compile.
         */
        compileSet: (ModuleSet, ModuleSet.Planner) -> ModuleSetBuild = { set, planner ->
            XdkLibraries.support.compileModuleSet(set, planner)
        },
    ) : AbstractAdapter() {
        private val compiler = CompilerCalls(compileSource, compileTree, analyzeCursor, compileSet)
        private val formattingPreferences = AtomicReference<FormattingConfig?>()

        override var editorFormattingConfig: FormattingConfig?
            get() = formattingPreferences.get()
            set(value) = formattingPreferences.set(value)

        internal constructor(
            compileSource: (Source, ErrorListener) -> EmbeddingSupport.Compilation,
            compileTree: (ModuleInfo, ErrorListener) -> EmbeddingSupport.Compilation,
            analyzeCursor: (Source, ModuleInfo?, Long, ErrorListener) -> EmbeddingSupport.PartialAnalysis =
                { source, sources, cursor, errors ->
                    analyzeIncomplete(source, sources, cursor, null, errors)
                },
        ) : this(
            { source, _, errors -> compileSource(source, errors) },
            { sources, _, errors -> compileTree(sources, errors) },
            { source, sources, cursor, _, errors -> analyzeCursor(source, sources, cursor, errors) },
        )

        internal constructor(
            compileSource: (Source, ErrorListener) -> EmbeddingSupport.Compilation,
        ) : this(
            compileSource,
            { sources, errs -> XdkLibraries.support.compileModule(sources, null, errs) },
        )

        constructor() :
            this(
                { source, repository, errors -> XdkLibraries.support.compileModule(source, repository, errors) },
                { sources, repository, errors -> XdkLibraries.support.compileModule(sources, repository, errors) },
                ::analyzeIncomplete,
            )

        internal fun compilerQueueSnapshot(): Map<String, Any> = queueTrace.snapshot()

        /**
         * How many times a change has retired analyses or the queries on them, as their sources changed: the server tells
         * by it whether a change of its own did, which a query whose work ends so answers for.
         */
        internal fun retirements(): Long = synchronized(lifecycle) { retirements }

        /** The bundled libraries that the workspace's own modules replace ([XdkLibraryReplacement]). */
        internal fun replacedLibraries(): Set<String> = synchronized(lifecycle) { project.replaced }

        /** The workspace folders that hold a module built against a [replacedLibraries] library, as file URIs. */
        internal fun replacedFolders(): List<String> =
            synchronized(lifecycle) {
                val built = project.onReplaced.mapNotNull(project.modules::get)
                discovery.get().folders.filter { folder -> built.any { XdkLibraryReplacement.folderOf(it, listOf(folder)) != null } }
            }.map { it.toURI().toString() }

        /**
         * The workspace folders that hold a module the server does not build or run ([XdkProject.gradleOnly]), by file URI,
         * each with why, as the editors say it after the folder's name ([XdkProject.noEmbedded]).
         */
        internal fun gradleFolders(): Map<String, String> =
            synchronized(lifecycle) {
                val graph = project
                discovery.get().folders.mapNotNull { folder ->
                    val held = graph.modules.values.filter { XdkLibraryReplacement.folderOf(it, listOf(folder)) != null }
                    graph.noEmbedded(held.map { it.name })?.let { folder.toURI().toString() to it.reason }
                }
            }.toMap()

        /** Called each time [replacedLibraries] changes, under the adapter's lock, so it must not block. */
        @Volatile
        private var replacedLibrariesChanged: () -> Unit = {}

        /** Has [listener] called each time [replacedLibraries] changes, under the adapter's lock: it must not block. */
        internal fun onReplacedLibraries(listener: () -> Unit) {
            replacedLibrariesChanged = listener
        }

        internal fun compilerProgressDescription(): String? = queueTrace.progressDescription()

        /**
         * Runs [work] on the compiler's worker, one at a time with the compiles, so that nothing a compile changes changes
         * while it runs, as a heap report's walk of what the adapter holds ([heapRoots]) needs.
         */
        internal fun <T> onCompilerWorker(
            name: String,
            work: () -> T,
        ): CompletableFuture<T> = libraryQuery(name, "server") { work() }

        /**
         * The compiled code of the module [name]'s methods named [method], or of all of them, from [moduleAsync]'s trees:
         * a workspace module's from its build in memory, a binary dependency's or a bundled library's from its module;
         * null for a module that the workspace knows none of.
         */
        internal fun compiledCodeAsync(
            name: String,
            method: String?,
        ): CompletableFuture<XdkCompiledCode?> =
            moduleAsync<XdkCompiledCode?>("compiled-code", name, XdkCompiledCode::NotCompiled) { modules, origin ->
                // the copies that a read-through repository makes are linked, never the bundle's trees, which compiles share;
                // a module that it fails to copy it answers as missing, and its listener hears why
                val copies = ErrorList()
                val repository =
                    LinkedRepository(true, copies, BuildRepository(), modules, EmbeddingSupport.instance().configuredRepository)
                val code =
                    repository.loadModule(name)?.fileStructure?.let { file ->
                        file.linkModules(repository, false)?.let {
                            XdkCompiledCode.Unavailable(
                                "The module $name, or one that it imports, imports ${it.name}, which neither the workspace nor the " +
                                    "XDK has, or has at the version that it asks for.",
                            )
                        } ?: XdkCompiledCode.of(file, method, origin)
                    }
                copies.errors.firstOrNull()?.let { XdkCompiledCode.Unavailable("The server could not copy a module: ${it.messageText}") }
                    ?: code
            }

        /**
         * The members of the type that [type] names in the module-colon form, as `ecstasy:maps.Map`, as the compiler's
         * type information has them, at private access or at public, from [membersAsync]. The module is the workspace's
         * that has the type's declaration in [uri]; for a type declared elsewhere, the dependency or bundled library whose
         * unqualified name the form starts with: null when none has it, and unavailable when several have it.
         */
        internal fun typeMembersAsync(
            type: String,
            uri: String,
            private: Boolean,
        ): CompletableFuture<XdkTypeMembers?> {
            val unqualified = type.substringBefore(':')
            val path = type.substringAfter(':', "").split('.').filter(String::isNotEmpty)
            val modules =
                synchronized(lifecycle) {
                    project.scope(uri)?.let { root ->
                        project.modules.values
                            .filter { it.uri == root }
                            .map { it.name }
                    }
                        ?: (dependencies.modules.keys + XdkLibraries.moduleNames).filter { it.substringBefore('.') == unqualified }
                }
            val name = modules.singleOrNull()
            return when {
                name != null -> {
                    membersAsync(name, path, private)
                }

                modules.isEmpty() -> {
                    CompletableFuture.completedFuture(null)
                }

                else -> {
                    CompletableFuture.completedFuture(
                        XdkTypeMembers.Unavailable("Several modules are named `$unqualified`: ${modules.sorted().joinToString()}."),
                    )
                }
            }
        }

        /**
         * The members of the type at [path] in the module [name] ([XdkTypeMembers.of]), from a compile of a module that only
         * imports it, against [moduleAsync]'s trees.
         */
        private fun membersAsync(
            name: String,
            path: List<String>,
            private: Boolean,
        ): CompletableFuture<XdkTypeMembers?> =
            moduleAsync<XdkTypeMembers?>("type-members", name, XdkTypeMembers::NotCompiled) { modules, origin ->
                val errors = ErrorList()
                val compilation = compiler.compileSource(XdkTypeMembers.importing(name), modules, errors)
                XdkTypeMembers.of(compilation, name, path, private, origin, errors)
            }

        /**
         * What [use] makes of the module [name], on the compiler's worker, given a repository of trees of their own of the
         * modules that it needs: a workspace module's come from its build in memory ([buildAsync]), of its sources as they
         * are now, saved or not, which writes no file and fails as a build does, refused or [notCompiled]; a binary
         * dependency's are the workspace's dependencies, and a bundled library's none, as it imports only the XDK's other
         * libraries, which a compile finds in the XDK, as [compiledCodeAsync] finds the library itself.
         */
        private fun <T> moduleAsync(
            task: String,
            name: String,
            notCompiled: (List<Diagnostic>) -> T,
            use: (modules: BuildRepository, origin: XdkModuleOrigin) -> T,
        ): CompletableFuture<T> {
            fun of(
                modules: Collection<XdkDependency>,
                origin: XdkModuleOrigin,
            ) = libraryQuery<T>(task, "server") {
                use(BuildRepository().apply { modules.forEach { storeModule(it.open().module) } }, origin)
            }
            val (source, inputs) = synchronized(lifecycle) { (name in project.modules) to dependencies }
            return when {
                source -> {
                    buildAsync(name, rebuild = false).thenCompose { built ->
                        when {
                            built.cancelled -> CompletableFuture.failedFuture(CancellationException("The build of `$name` stopped"))
                            built.succeeded -> of(built.artifacts, XdkModuleOrigin.SOURCES)
                            else -> CompletableFuture.completedFuture(notCompiled(built.diagnostics))
                        }
                    }
                }

                else -> {
                    inputs.modules[name]?.let { of(inputs.modules.values, XdkModuleOrigin.DEPENDENCY) }
                        ?: of(emptyList(), XdkModuleOrigin.BUNDLED)
                }
            }
        }

        /**
         * The problems of [text], a whole module's source that no file holds, named [name] in their locations: compiled on
         * the compiler's worker against the libraries that the workspace's modules compile against, as a check that
         * changes no analysis, build or diagnostics of the workspace, and installs nothing.
         */
        internal fun checkSourceAsync(
            text: String,
            name: String,
        ): CompletableFuture<List<Diagnostic>> =
            onCompilerWorker("check-source") {
                val inputs = synchronized(lifecycle) { dependencies }
                val heard = ErrorList()
                val source = Source(text, name)
                val compilation = compiler.compileSource(source, inputs.open().repository, heard)
                // the compiler's crash is an error of the source, whose message keeps only the cause's
                heard.errors
                    .filter { it.code == EmbeddingSupport.ERR_INTERNAL }
                    .flatMap { it.params.filterIsInstance<Throwable>() }
                    .forEach { logger.warn("check-source: the compiler failed on {}", name, it) }
                val uris = mapOf(name to name)
                val declarations = XdkAst.declarationLocations(compilation.sourceTrees(), uris)
                heard.errors.map { it.toDiagnostic(source, uris, declarations) }
            }

        /**
         * What the adapter holds, as a heap report's roots, in the order in which it counts them: the bundled libraries and
         * the host's binary ones; then by workspace folder, each module's analysis, compiles, build and index entries; then
         * what the adapter keeps for the whole graph, and the open documents' text that the compiles read.
         */
        internal fun heapRoots(): List<HeapRoot> =
            synchronized(lifecycle) {
                val folders = discovery.get().folders
                val graph = project.modules.values.groupBy { XdkLibraryReplacement.folderOf(it, folders) }
                val loose =
                    (completed.keys + requests.keys + kept.keys).toSortedSet() -
                        project.modules.values
                            .map { it.uri }
                            .toSet()
                val indexed = diagnosticCache.snapshot()
                val navigated = navigationIndex.snapshot()

                fun holder(scope: String) =
                    XdkSources.file(scope)?.let { file ->
                        folders.filter { file.toPath().startsWith(it.toPath()) }.maxByOrNull { it.path.length }
                    }

                fun module(
                    folder: File?,
                    name: String,
                    scope: String,
                ): List<HeapRoot> {
                    val label = folder?.path ?: HeapRoot.NO_FOLDER
                    return listOf(
                        HeapRoot(label, name, "analysis", listOf(completed[scope])),
                        HeapRoot(label, name, "compiles", listOf(requests[scope], kept[scope])),
                        HeapRoot(label, name, "build", listOf(builds[name]?.takeIf { name in project.modules })),
                        HeapRoot(label, name, "diagnostic index", listOf(indexed.builds[scope])),
                        HeapRoot(label, name, "navigation index", listOf(navigated.builds[scope])),
                    )
                }
                buildList {
                    XdkLibraries.loadedModules().forEach { add(HeapRoot(HeapRoot.BUNDLED, it.name, "module", listOf(it))) }
                    // the compiler's singleton, with the repository and the connector that it is configured with, before the
                    // libraries' statics, whose configuration holds it too
                    add(HeapRoot(HeapRoot.BUNDLED, "", "embedding support", listOf(EmbeddingSupport.instance())))
                    add(
                        HeapRoot(
                            HeapRoot.BUNDLED,
                            "",
                            "libraries and their sources",
                            listOf(XdkLibraries::class.java, XdkLibrarySources::class.java, XdkAutoImports::class.java),
                        ),
                    )
                    dependencies.modules.forEach { (name, artifact) ->
                        add(HeapRoot(HeapRoot.BINARIES, name, "artifact", listOf(artifact)))
                    }
                    (folders + null).forEach { folder ->
                        // in build order, so that a reference into a dependency's objects counts for the dependency
                        graph[folder].orEmpty().forEach { addAll(module(folder, it.name, it.uri)) }
                        loose.filter { holder(it) == folder }.forEach { addAll(module(folder, it.substringAfterLast('/'), it)) }
                    }
                    add(HeapRoot(HeapRoot.ADAPTER, "", "diagnostic index", listOf(indexed)))
                    add(HeapRoot(HeapRoot.ADAPTER, "", "navigation index", listOf(navigated)))
                    add(HeapRoot(HeapRoot.ADAPTER, "", "code actions", listOf(actionCache)))
                    add(HeapRoot(HeapRoot.ADAPTER, "", "module graph", listOf(project, dependencies, discovery.get())))
                    add(HeapRoot(HeapRoot.ADAPTER, "", "queries", listOf(cursors, renames, projectQueries, libraryQueries)))
                    add(HeapRoot(HeapRoot.DOCUMENTS, "", "compiler overlays", listOf(overlays.toMap(), scopes.toMap())))
                }.filter { root -> root.objects.any { it != null } }
            }

        override val displayName: String = "XDK"

        /** Queries read completed module analyses, which are immutable and replaced whole on each edit. */
        override val concurrentQueries: Boolean get() = true

        override val capabilities: Set<AdapterCapability> =
            setOf(
                AdapterCapability.COMPLETION,
                AdapterCapability.INLINE_COMPLETION,
                AdapterCapability.HOVER,
                AdapterCapability.DEFINITION,
                AdapterCapability.DECLARATION,
                AdapterCapability.REFERENCES,
                AdapterCapability.DOCUMENT_SYMBOL,
                AdapterCapability.DOCUMENT_HIGHLIGHT,
                AdapterCapability.SELECTION_RANGE,
                AdapterCapability.FOLDING_RANGE,
                AdapterCapability.WORKSPACE_SYMBOL,
                AdapterCapability.TYPE_HIERARCHY,
                AdapterCapability.TYPE_DEFINITION,
                AdapterCapability.IMPLEMENTATION,
                AdapterCapability.CALL_HIERARCHY,
                AdapterCapability.SIGNATURE_HELP,
                AdapterCapability.SEMANTIC_TOKENS,
                AdapterCapability.INLAY_HINT,
                AdapterCapability.INLINE_VALUE,
                AdapterCapability.RENAME,
                AdapterCapability.CODE_ACTION,
                AdapterCapability.FORMATTING,
                AdapterCapability.RANGE_FORMATTING,
                AdapterCapability.ON_TYPE_FORMATTING,
                AdapterCapability.DOCUMENT_LINK,
                AdapterCapability.CODE_LENS,
                AdapterCapability.LINKED_EDITING,
            )

        /** Workspace discovery inputs and the catalog built from them, including any configuration problem. */
        private data class Discovery(
            val folders: List<File> = emptyList(),
            val explicit: Boolean = false,
            val buildModel: Boolean = false,
            /** Whether the source modules are a Gradle model's own: every module of its composite build. */
            val composite: Boolean = false,
            val problem: String? = null,
            /** Each discovered module root whose name another root declares too, with those others' roots. */
            val duplicates: Map<String, List<String>> = emptyMap(),
            val catalog: XdkWorkspaceDiscovery.Catalog = XdkWorkspaceDiscovery.Catalog(),
            /** What the editor and the user's settings leave out of the walk, beside discovery's own rules. */
            val exclusions: XdkWorkspaceDiscovery.Exclusions = XdkWorkspaceDiscovery.Exclusions.NONE,
        )

        private val discovery = AtomicReference(Discovery())

        /** The server's own settings, which [configure] gives at the handshake; the defaults until then. */
        private val serverOptions = AtomicReference(ServerOptions())

        /** Takes the server's own [options], before the workspace is initialized. */
        internal fun configure(options: ServerOptions) = serverOptions.set(options)

        /** Whether the workspace's modules may replace the bundled libraries of their names ([XdkLibraryReplacement]). */
        internal fun replacesLibraries(): Boolean = serverOptions.get().replaceLibraries

        /** Discovers the workspace's sources, and reports how many folders it walks, and then how many modules it found. */
        override fun initializeWorkspace(
            workspaceFolders: List<String>,
            progressReporter: ((String, Int) -> Unit)?,
        ) {
            val folders =
                discovery
                    .updateAndGet {
                        it.copy(folders = workspaceFolders.map { path -> File(path).canonicalFile }.distinct())
                    }.folders
                    .size
            gradleFoldersMoved()
            progressReporter?.invoke("Discovering the Ecstasy sources of ${counted(folders, "workspace folder")}", 0)
            refreshDiscoveredSources()
            val modules = synchronized(lifecycle) { project.modules.size }
            progressReporter?.invoke(
                "Compiler source graph discovered: ${counted(modules, "module")} in ${counted(folders, "folder")}",
                100,
            )
        }

        private fun counted(
            count: Int,
            noun: String,
        ) = "$count $noun${if (count == 1) "" else "s"}"

        /** Returns retired scopes so the server can rebuild current document versions. */
        fun refreshDiscoveredSources(): Set<String> = scanDiscoveredSources()?.install?.invoke().orEmpty()

        /** What discovery leaves out beside its own rules, as [excludeSources] last set it. */
        internal fun sourceExclusions(): XdkWorkspaceDiscovery.Exclusions = discovery.get().exclusions

        /**
         * Takes what discovery leaves out of the workspace beside its own rules: the editor's excluded folders and the
         * exclude globs ([XdkWorkspaceDiscovery.Exclusions]). The walk, file events and documents read them from now on;
         * the caller rescans, as [discoverSourceModules] does, to drop what the last walk found there. Other exclusions
         * stop a walk or events under way, whose caller tries again; the same ones change nothing.
         */
        internal fun excludeSources(exclusions: XdkWorkspaceDiscovery.Exclusions) {
            val before = discovery.getAndUpdate { if (it.exclusions == exclusions) it else it.copy(exclusions = exclusions) }
            if (before.exclusions != exclusions) {
                logger.info(
                    "Source discovery leaves out {} excluded folders and the globs {}",
                    exclusions.folders.size,
                    exclusions.globs,
                )
            }
        }

        /**
         * A workspace rescan, taken without holding any lock so that a slow filesystem walk never delays
         * editing. [install] adopts it and returns the affected scopes, or null when an edit, a closed
         * adapter or a newer graph changed what the scan read, in which case the caller scans again.
         */
        class DiscoveryScan internal constructor(
            val install: () -> Set<String>?,
        )

        /** Rescans the discovered workspace; null when an explicit graph leaves nothing to discover. */
        fun scanDiscoveredSources(): DiscoveryScan? {
            val settings = discovery.get()
            if (settings.explicit) return null
            val (buffers, previous) = synchronized(lifecycle) { overlays.toMap() to project }
            val superseded = { closed || discovery.get() !== settings }
            val catalog =
                try {
                    settings.catalog.rescan(settings.folders, buffers, settings.exclusions, superseded)
                } catch (failure: RuntimeException) {
                    // a superseded walk stops by aborting tokenization; the caller scans again
                    if (superseded()) return DiscoveryScan { null } else throw failure
                }
            return DiscoveryScan { installDiscoveredCatalog(catalog, settings, previous) { overlays == buffers } }
        }

        /**
         * Incremental header update; callers refresh these scopes at their current document versions.
         */
        fun updateDocument(
            uri: String,
            content: String,
        ): Set<String> {
            val snapshot =
                synchronized(lifecycle) {
                    if (closed || isLibraryDocument(uri) || overlays[uri] == content) {
                        return emptySet()
                    }
                    overlays[uri] = content
                    discovery.get() to project
                }
            return refreshDocumentHeader(uri, content, snapshot.first, snapshot.second)
        }

        private fun refreshDocumentHeader(
            uri: String,
            content: String?,
            settings: Discovery,
            previous: XdkProject,
            closing: Boolean = false,
        ): Set<String> {
            val file = XdkSources.file(uri) ?: return emptySet()
            if (settings.explicit || !XdkWorkspaceDiscovery.includes(settings.folders, file, settings.exclusions)) {
                return emptySet()
            }
            val catalog =
                settings.catalog.withSource(file, content) { closed || discovery.get() !== settings }
            return installDiscoveredCatalog(catalog, settings, previous) {
                if (closing) uri !in overlays else overlays[uri] == content
            }.orEmpty()
        }

        /**
         * Applies file events to the discovered sources, reading only the files and folders they name, and returns
         * the retired scopes. The server calls this before reading its next message, so a request sent after the
         * events sees them and no later walk retires it; [scanDiscoveredSources] then only catches events the watcher
         * missed. Null when concurrent discovery changes, such as a background walk installing, kept the update from
         * being installed each time it was tried.
         */
        fun applyFileEvents(uris: Collection<String>): Set<String>? {
            val paths = uris.mapNotNull(XdkSources::file).distinct()
            repeat(MAX_EVENT_ATTEMPTS) {
                val settings = discovery.get()
                if (settings.explicit || paths.isEmpty()) return emptySet()
                val (buffers, previous) = synchronized(lifecycle) { overlays.toMap() to project }
                val superseded = { closed || discovery.get() !== settings }
                val catalog =
                    try {
                        settings.catalog.withEvents(settings.folders, paths, buffers, settings.exclusions, superseded)
                    } catch (failure: RuntimeException) {
                        // a superseded read stops by aborting tokenization; read again from the newer catalog
                        if (superseded()) null else throw failure
                    }
                catalog?.let { installDiscoveredCatalog(it, settings, previous) { overlays == buffers } }?.let { return it }
            }
            return null
        }

        /** Null when an edit, a closed adapter or a newer graph or catalog kept [catalog] from being installed. */
        private fun installDiscoveredCatalog(
            catalog: XdkWorkspaceDiscovery.Catalog,
            settings: Discovery,
            previous: XdkProject,
            current: () -> Boolean,
        ): Set<String>? {
            if (synchronized(lifecycle) { closed }) return null
            val discovered = catalog.modules(previous.modules.values, settings.folders, replacesLibraries())
            // a name that two module files declare leaves the graph, so that the rest of the workspace stays in it:
            // each of those files is analyzed on its own, and a warning names the others
            val duplicates =
                discovered
                    .groupBy { it.name }
                    .values
                    .filter { it.size > 1 }
                    .flatMap { same -> same.map { module -> module.uri to same.filter { it !== module }.map { it.uri } } }
                    .toMap()
            val candidate = runCatching { XdkProject(discovered.filter { it.uri !in duplicates }) }
            val failure = candidate.exceptionOrNull()
            if (failure != null && failure !is IllegalArgumentException) throw failure
            val problem = failure?.message
            return installSourceModules(
                (candidate.getOrNull() ?: previous).modules.values.toList(),
                explicit = false,
                force = settings.problem != problem || settings.duplicates != duplicates,
            ) {
                !closed &&
                    project === previous &&
                    current() &&
                    discovery.compareAndSet(
                        settings,
                        settings.copy(catalog = catalog, problem = problem, duplicates = duplicates),
                    )
            }
        }

        fun changeWorkspaceFolders(
            added: List<String>,
            removed: List<String>,
        ): Set<String> {
            updateWorkspaceFolders(added, removed)
            return refreshDiscoveredSources()
        }

        /** Records the folders to discover; the next [scanDiscoveredSources] reads them. */
        fun updateWorkspaceFolders(
            added: List<String>,
            removed: List<String>,
        ) {
            val deleted = removed.mapNotNull(XdkSources::file).toSet()
            discovery.updateAndGet { settings ->
                settings.copy(
                    folders =
                        (
                            settings.folders.filterNot { it in deleted } +
                                added.mapNotNull(XdkSources::file)
                        ).distinct(),
                )
            }
            gradleFoldersMoved()
        }

        /**
         * Tells the listener of [replacedLibraries] that the folders changed while a module builds and runs with Gradle,
         * as [gradleFolders] then changes: a build model applied at initialize comes before the workspace's folders.
         */
        private fun gradleFoldersMoved() {
            synchronized(lifecycle) { if (project.gradleOnly.isNotEmpty()) replacedLibrariesChanged() }
        }

        override val readOnlyDocumentSchemes = setOf(XdkLibrarySources.SCHEME)

        override fun readOnlyDocument(uri: String): ReadOnlyDocument? =
            synchronized(lifecycle) {
                if (closed) {
                    null
                } else {
                    XdkLibrarySources.document(uri) ?: dependencies.modules.values.firstNotNullOfOrNull { dependency ->
                        dependency.snapshot(uri)?.let(dependency.documents::get)
                    }
                }
            }

        /** Whether [uri] is a library's document: its source's read-only copy, or a document of a library dependency. */
        internal fun isLibraryDocument(uri: String): Boolean =
            uri.startsWith("${XdkLibrarySources.SCHEME}:") ||
                XdkLibrarySources.owns(uri) || synchronized(lifecycle) { dependencies.modules.values.any { it.snapshot(uri) != null } }

        /**
         * Whether [uri] is a library document that is not compiled. A library source's read-only copy is compiled, which
         * gives its outline, whether navigation, a compile that names one of its declarations or a stack frame wrote it,
         * and so is its ecstasy-library content, as the copy. None of a copy's diagnostics are reported.
         */
        private fun isUncompiledLibraryDocument(uri: String): Boolean = isLibraryDocument(uri) && !XdkLibrarySources.isCopy(uri)

        internal fun libraryConfiguration(): List<Map<String, Any>> =
            synchronized(lifecycle) {
                dependencies.modules.values.map { dependency ->
                    mapOf(
                        "module" to dependency.module,
                        "revision" to dependency.revision,
                        "readOnly" to true,
                        "sources" to dependency.documents.values.map { it.uri },
                    )
                }
            }

        /**
         * Library queries share compiler serialization, cancellation, tracing and shutdown; [query] can ask whether its
         * own was cancelled while it runs.
         */
        private fun <T> libraryQuery(
            name: String,
            uri: String,
            query: (cancelled: () -> Boolean) -> T,
        ): CompletableFuture<T> =
            synchronized(lifecycle) {
                if (closed) return closedAdapter()
                val result = CompletableFuture<T>()
                val task =
                    queueTrace.task(name, uri, result) {
                        try {
                            if (!result.isDone) result.complete(query(result::isCancelled))
                        } catch (failure: Exception) {
                            result.completeExceptionally(failure)
                        } catch (failure: Error) {
                            result.completeExceptionally(failure)
                            throw failure
                        } finally {
                            libraryQueries.remove(result)
                        }
                    }
                libraryQueries[result] = task
                result.whenComplete { _, _ ->
                    if (result.isCancelled) {
                        libraryQueries.remove(result)
                        compiles.remove(task)
                    }
                }
                compiles.execute(task.ready())
                result
            }

        /**
         * Compile [target] (a module name or root URI) and its source dependencies, or when [target] is null the
         * source modules of the workspace folder [folder] and their dependencies, or every source module without
         * one, into memory, where a run takes the modules from ([XdkBuildResult.artifacts]), and with [write] into the
         * embedded build directory of the owning workspace folder too. Shares the compiler worker with editor analysis, so
         * it never runs concurrently with another compilation. Refused when a module it builds is built against a
         * replaced library ([XdkLibraryReplacement]) or with another XDK ([XdkProject.gradleOnly]).
         */
        fun buildAsync(
            target: String?,
            rebuild: Boolean,
            fallback: String? = null,
            folder: String? = null,
            write: Boolean = false,
        ): CompletableFuture<XdkBuildResult> =
            synchronized(lifecycle) {
                if (closed) return closedAdapter()
                val graph = project
                val inputs = dependencies
                val find = { name: String ->
                    graph.modules[name] ?: graph.modules.values.firstOrNull { it.uri == name || it.uri == graph.scope(name) }
                }
                // a root URI that names no module any more, as after its file moved, gives way to the module's name
                val module = target?.let { find(it) ?: fallback?.let(find) }
                if (target != null && module == null) {
                    return CompletableFuture.failedFuture(IllegalArgumentException("Unknown source module: $target"))
                }
                val within = folder?.let { XdkSources.file(it) }?.takeIf { module == null }
                val order =
                    when {
                        module != null -> graph.buildOrder(module.uri)

                        within != null -> {
                            val roots = graph.modules.values.filter { XdkLibraryReplacement.folderOf(it, listOf(within)) != null }
                            val names = roots.flatMapTo(hashSetOf()) { root -> graph.buildOrder(root.uri).map { it.name } }
                            graph.buildOrder().filter { it.name in names }
                        }

                        else -> graph.buildOrder()
                    }
                // the reason of what was asked for, the module or the folder's modules, as the editors give a folder's
                val asked =
                    module?.let { listOf(it.name) }
                        ?: within?.let { folder ->
                            graph.modules.values
                                .filter { XdkLibraryReplacement.folderOf(it, listOf(folder)) != null }
                                .map { it.name }
                        }
                graph.noEmbedded(asked ?: order.map { it.name })?.let { refused ->
                    return CompletableFuture.failedFuture(requestFailed(refused.refusal))
                }
                val output = within ?: buildFolder(module ?: order.firstOrNull())
                val scope = module?.uri ?: output.toURI().toString()
                // the exact text the editor shows now, saved or not; later edits are not part of this build
                val snapshot = overlays.toMap()
                val problem = discovery.get().problem
                val result = CompletableFuture<XdkBuildResult>()
                lateinit var task: CompilerQueueTrace.Work
                task =
                    queueTrace.task("embedded-build", scope, result) {
                        try {
                            if (!result.isDone) {
                                val built =
                                    build(
                                        scope,
                                        order,
                                        snapshot,
                                        inputs,
                                        graph,
                                        problem,
                                        output,
                                        rebuild,
                                        write,
                                        result,
                                    ).copy(id = task.id)
                                logger.info(
                                    "embedded build: build={} scope={} outcome={} modules={}",
                                    built.id,
                                    scope,
                                    when {
                                        built.cancelled -> "cancelled"
                                        built.succeeded -> "succeeded"
                                        else -> "failed"
                                    },
                                    built.modules.joinToString(",") { it.logged + if (it.reused) "(reused)" else "" },
                                )
                                result.complete(built)
                            }
                        } catch (failure: Exception) {
                            result.completeExceptionally(failure)
                        } catch (failure: Error) {
                            result.completeExceptionally(failure)
                            throw failure
                        }
                    }
                result.whenComplete { _, _ -> if (result.isCancelled) compiles.remove(task) }
                compiles.execute(task.ready())
                yieldCopyCompiles()
                result
            }

        /**
         * Compiles [order] from [snapshot] through the same closure compile as editor analysis, so a module
         * whose sources and dependency revisions are unchanged since it was last compiled is not compiled
         * again, unless [rebuild]. Runs on the compiler worker.
         */
        private fun build(
            scope: String,
            order: List<XdkSourceModule>,
            snapshot: Map<String, String>,
            inputs: XdkDependencies,
            graph: XdkProject,
            problem: String?,
            folder: File,
            rebuild: Boolean,
            write: Boolean,
            result: CompletableFuture<XdkBuildResult>,
        ): XdkBuildResult {
            if (problem != null) {
                return XdkBuild.failed(
                    folder,
                    Diagnostic(
                        Location(scope, 0, 0, 0, 0),
                        Diagnostic.Severity.ERROR,
                        problem,
                        Diagnostic.Codes.SOURCE_GRAPH,
                        Diagnostic.SOURCE,
                    ),
                )
            }
            val binaries =
                XdkDependencies(
                    inputs.modules
                        .filterKeys { it !in graph.modules }
                        .values
                        .toList(),
                )
            val finish = if (write) ::written else XdkBuild::compiled
            if (order.isEmpty()) return finish(emptyList(), binaries, folder)
            val cancelled = { closed || result.isCancelled }
            // a compile ends cancelled when its modules' files change on disk while it runs: an editor's compile runs
            // again on the change's file event, but nothing runs a build again, so it compiles again itself, from the
            // files as they are then, as when the editor saves a file just as the build for a run starts
            repeat(MAX_BUILD_ATTEMPTS) { attempt ->
                val built = compileBuild(scope, order, snapshot, inputs, graph, binaries, folder, rebuild, finish, cancelled)
                if (built != null || cancelled()) return built ?: XdkBuild.cancelled(folder)
                logger.info(
                    "embedded build: scope={} inputs changed while compiling, attempt {} of {}",
                    scope,
                    attempt + 1,
                    MAX_BUILD_ATTEMPTS,
                )
            }
            // the build says why it stopped, which no one cancelled, and not only the log
            return XdkBuild.cancelled(folder).copy(
                diagnostics =
                    listOf(
                        Diagnostic(
                            Location(scope, 0, 0, 0, 0),
                            Diagnostic.Severity.ERROR,
                            "The build stopped: its modules' files changed on disk while it compiled, each of the " +
                                "$MAX_BUILD_ATTEMPTS times it compiled them",
                            Diagnostic.Codes.BUILD_INPUTS_CHANGED,
                            Diagnostic.SOURCE,
                        ),
                    ),
            )
        }

        /** What the compile produced, written as [XdkBuild.write] does; the request fails when that cannot be written. */
        private fun written(
            modules: List<XdkBuildModule>,
            binaries: XdkDependencies,
            folder: File,
        ): XdkBuildResult =
            try {
                XdkBuild.write(modules, binaries, folder)
            } catch (failure: IOException) {
                throw requestFailed("The compiled modules could not be written: ${failure.message}")
            }

        /**
         * A request failure with the reason, which the editors show, and not an internal error, which lsp4j logs with its
         * stack trace and answers with "Internal error." alone (#926).
         */
        private fun requestFailed(reason: String) = ResponseErrorException(ResponseError(ResponseErrorCode.RequestFailed, reason, null))

        /**
         * One compile of a build's [order], as [build] describes; null when it ended cancelled, by [cancelled] or by a
         * change of its modules' files on disk while it compiled.
         */
        private fun compileBuild(
            scope: String,
            order: List<XdkSourceModule>,
            snapshot: Map<String, String>,
            inputs: XdkDependencies,
            graph: XdkProject,
            binaries: XdkDependencies,
            folder: File,
            rebuild: Boolean,
            finish: (List<XdkBuildModule>, XdkDependencies, File) -> XdkBuildResult,
            cancelled: () -> Boolean,
        ): XdkBuildResult? {
            val compile = Request(scope, scope, snapshot, inputs, graph, null, queueTrace, {}, buildCancelled = cancelled)
            return try {
                val modules =
                    buildClosure(compile, order, { !rebuild }) { module, analysis, reused, sources ->
                        XdkBuildModule(
                            module,
                            analysis.artifact?.takeIf { analysis.succeeded },
                            analysis.diagnostics,
                            skipped = analysis.diagnostics.any { it.code == Diagnostic.Codes.DEPENDENCY_FAILED },
                            reused = reused,
                            sources =
                                sources
                                    ?.inputs
                                    ?.text
                                    ?.entries
                                    ?.associate { (file, text) -> sources.uri(file) to XdkBuild.sha256(text) }
                                    .orEmpty(),
                            texts = sources?.inputs?.text.orEmpty(),
                            dependencies = analysis.inputs.modules.mapValues { (_, artifact) -> artifact.revision },
                        )
                    }
                finish(modules, binaries, folder)
            } catch (_: CancellationException) {
                null
            }
        }

        /**
         * The text of the source file [file], a canonical file, as the editor has it now, saved or not, or as it is on
         * disk when it is not open; null when it can be read neither way.
         */
        fun sourceText(file: File): String? =
            synchronized(lifecycle) { overlays.entries.firstOrNull { XdkSources.file(it.key) == file }?.value }
                ?: runCatching { XdkSources.read(file) }.getOrNull()

        /**
         * The tests of each source module, from its latest compilation: its own while an editor has one of its files
         * open, which follows the editor's text, or else the workspace pull's, as last made, which follows its files;
         * a module without tests is left out.
         */
        fun tests(): List<XdkModuleTests> =
            testsByModule().mapNotNull { (source, tests) -> tests?.let { XdkModuleTests(source.name, source.uri, it) } }

        /**
         * The tests of each source module, as [tests] lists them, once the workspace pull's compile is that of the
         * modules' sources as they are now: the one a pull makes, which this makes too if no pull has since they
         * changed, and which compiles no module whose inputs are those of its last. A change of the sources while that
         * compile waits or runs, such as a document's close, retires it, which no client asked for: the listing then
         * waits for the compile of the sources as they are after the change, as a client pulls again after a canceled
         * pull. Off the thread that retired it, which can be the one that dispatches the client's messages.
         */
        fun testsAsync(): CompletableFuture<List<XdkModuleTests>> =
            workspaceDiagnosticsAsync()
                .handleAsync { _, failure -> failure }
                .thenCompose { failure ->
                    when (failure) {
                        null -> CompletableFuture.completedFuture(tests())
                        is CancellationException -> testsAsync()
                        else -> CompletableFuture.failedFuture(failure)
                    }
                }

        /** The tests of each source module's root document, as [tests] has them, or null for a module with none. */
        fun testsByRoot(): Map<String, XdkTest?> = testsByModule().associate { (source, tests) -> source.uri to tests }

        private fun testsByModule(): List<Pair<XdkSourceModule, XdkTest?>> {
            val detached = diagnosticCache.snapshot().builds
            val (modules, open) = synchronized(lifecycle) { project.buildOrder() to overlays.keys.map(::analysisScope).toSet() }
            return modules.map { source ->
                val own = module(source.uri)?.tests
                source to if (analysisScope(source.uri) in open) own ?: detached[source.uri]?.tests else detached[source.uri]?.tests ?: own
            }
        }

        /** The modules [uri]'s Run lenses run, each with the zero-based line its lens is on. */
        internal fun runLensLines(uri: String): List<Pair<String, Int>> =
            runLenses(uri).mapNotNull { lens ->
                (lens.command?.arguments?.getOrNull(1) as? String)?.let { it to lens.range.start.line }
            }

        /** Entry methods the runner can call in the module [uri] belongs to, from its latest compilation. */
        private fun entryMethods(uri: String): List<String> = module(uri)?.entryMethods.orEmpty()

        private fun moduleDeclaration(node: AstNode): TypeCompositionStatement? =
            if (node is TypeCompositionStatement && node.category.id == Token.Id.MODULE) {
                node
            } else {
                node.childNodes().firstNotNullOfOrNull(::moduleDeclaration)
            }

        /** The workspace folder that owns [module]'s embedded build output and is its runs' working directory. */
        private fun buildFolder(module: XdkSourceModule?): File {
            val folders = discovery.get().folders
            return module?.let { owned -> folders.filter { owned.root.toPath().startsWith(it.toPath()) }.maxByOrNull { it.path.length } }
                ?: folders.firstOrNull()
                ?: module?.root?.parentFile
                ?: File(".").absoluteFile
        }

        override fun healthCheck(): Boolean =
            runCatching { XdkLibraries.configure() }
                .onFailure { logger.warn("healthCheck: the compiler could not be set up", it) }
                .isSuccess

        override fun compile(
            uri: String,
            content: String,
        ): CompilationResult = compileAsync(uri, content).join()

        override fun analysisScope(uri: String): String =
            synchronized(lifecycle) {
                project.scope(uri)?.let {
                    return it
                }
                XdkLibrarySources.fileOf(uri)?.let { copyScope(uri, it) }?.let {
                    return it
                }
                val root = XdkSources.moduleRoot(uri, overlays)
                if (root == XdkSources.file(uri)) {
                    scopes[uri] ?: root?.toURI()?.toString() ?: uri
                } else {
                    root?.toURI()?.toString() ?: uri
                }
            }

        /**
         * Called under lifecycle. The scope of [uri] when it is a library source's read-only copy: its whole library,
         * whose sources [XdkLibrarySources.libraryRoot] writes beside it, unless [compilesLibraries] says not to, or
         * the copy itself, compiled on its own; null for any other file.
         */
        private fun copyScope(
            uri: String,
            file: File,
        ): String? {
            if (!XdkLibrarySources.isCopy(uri)) return null
            val library = if (compilesLibraries()) XdkLibrarySources.libraryRoot(file) else null
            return library?.toURI()?.toString() ?: scopes[uri] ?: file.toURI().toString()
        }

        /**
         * Called under lifecycle. Whether a copy is compiled with its whole library: the setting says so and the heap
         * fits the compile. A heap that does not is logged, once.
         */
        private fun compilesLibraries(): Boolean {
            if (!serverOptions.get().compileLibraries) return false
            if (XdkLibrarySources.fitsLibraries()) return true
            if (!smallHeapLogged) {
                smallHeapLogged = true
                logger.warn(
                    "XDK sources compile each on their own: a library's whole compile needs a maximum heap of 1 GB, and this server has {} MB",
                    Runtime.getRuntime().maxMemory() shr 20,
                )
            }
            return false
        }

        /** One operation's ownership view; canonicalize each open path once, without a stale cache. */
        internal fun analysisScopes(uris: Collection<String>): Map<String, String> =
            synchronized(lifecycle) {
                val files = (uris + overlays.keys).distinct().associateWith(XdkSources::file)
                val openFiles = overlays.keys.mapNotNull(files::get).toSet()
                uris.associateWith { uri ->
                    val file = files[uri]
                    file?.let(project::scope) ?: file?.let { copyScope(uri, it) } ?: file?.let {
                        val root = XdkSources.moduleRoot(it, openFiles)
                        if (root == file) scopes[uri] ?: root.toURI().toString() else root.toURI().toString()
                    } ?: uri
                }
            }

        /** Unsaved source buffers do not change the resource files read from disk. */
        internal fun affectedSourceScopes(uri: String): Set<String> = synchronized(lifecycle) { project.affected(analysisScope(uri)) }

        override fun affectedAnalysisScopes(uri: String): Set<String> =
            synchronized(lifecycle) {
                project.orderedScopes(inputScopes(uri).flatMapTo(linkedSetOf(), project::affected))
            }

        /**
         * Only filesystem refreshes may coalesce against compiled inputs; editor changes still retire
         * queries. A module no analysis read counts as changed if [unread].
         */
        internal fun changedFileScopes(
            uri: String,
            unread: Boolean = true,
        ): Set<String> =
            synchronized(lifecycle) {
                val file = XdkSources.file(uri)
                val openSources = XdkSources.texts(overlays)
                val changed =
                    inputScopes(uri).filter { scope ->
                        val module = project.modules.values.firstOrNull { it.uri == scope }
                        val root = module?.root ?: XdkSources.file(scope)
                        val running = requests[scope]?.takeUnless { it.result.isDone }
                        when {
                            file == null || root == null -> true

                            // judged against what the running analysis reads, which no finished one has yet
                            running != null -> !readsUnchanged(running, file, root, openSources)

                            else -> {
                                val inputs = sourceInputs(scope)
                                (inputs == null && unread) ||
                                    // A failed current analysis still owns its captured source inputs.
                                    // Only fallback builds can predate a failure (e.g. a missing dependency);
                                    // matching that old build must not suppress recovery after recreation.
                                    (
                                        completed[scope]?.sourceInputs == null &&
                                            project.affected(scope).any { completed[it]?.succeeded == false }
                                    ) ||
                                    (inputs != null && !XdkFileChanges.unchanged(file, root, inputs, openSources))
                            }
                        }
                    }
                project.orderedScopes(changed.flatMapTo(linkedSetOf(), project::affected))
            }

        /**
         * Whether an analysis read the file at [uri] otherwise than the disk has it now: a watcher's report of the file
         * with the text of its report before still changes what the server holds when one did, as a compile of a
         * dependency deleted and written back with its old text did (X49). A module no analysis read reads the disk when
         * one does.
         */
        internal fun readOtherwise(uri: String): Boolean = changedFileScopes(uri, false).isNotEmpty()

        /**
         * The sources of the open modules outside the graph that are no longer on disk as their analyses read them, each
         * a module's root or its member folder, for a change that no watcher reported: a workspace pull answers such a
         * module's closed members from its open document's analysis, and VS Code's watcher can miss every change in a
         * folder made with its subfolders in one go, as X27's. The pull reads the graph's own sources again each time
         * ([reportedDiagnostics]); this lists and reads these modules' as their analyses did, within one
         * [XdkFileChanges.ReadBudget] in all, starting at another module each time. It leaves alone a module whose
         * analysis runs, which reads them itself, one it can't tell of, as one too large, and one that it found changed
         * whose analysis has read nothing new since, as the refresh it asked for changed nothing that the analysis reads:
         * so that no difference that an analysis does not take in asks for a refresh at every pull.
         */
        internal fun unwatchedChanges(): List<String> {
            val analyzed =
                synchronized(lifecycle) {
                    val graph = project.modules.values.mapTo(hashSetOf()) { it.uri }
                    val open = scopes.values.toSet()
                    unwatchedFound.keys.retainAll(open)
                    val candidates =
                        open
                            .filter { it !in graph && !XdkLibrarySources.isCopy(it) && requests[it]?.result?.isDone != false }
                            .mapNotNull { scope -> completed[scope]?.sourceInputs?.let { scope to it } }
                            .filter { (scope, inputs) -> unwatchedFound[scope] != inputs }
                    if (candidates.isEmpty()) return emptyList()
                    val turn = (unwatchedTurns++ % candidates.size).toInt()
                    candidates.drop(turn) + candidates.take(turn)
                }
            val openSources = XdkSources.texts(synchronized(lifecycle) { overlays.toMap() })
            val budget = XdkFileChanges.ReadBudget()
            return analyzed
                .flatMap { (scope, inputs) ->
                    val root = XdkSources.file(scope) ?: return@flatMap emptyList()
                    val changed = XdkFileChanges.changedSources(root, inputs, openSources, budget) ?: return@flatMap emptyList()
                    synchronized(lifecycle) {
                        if (changed.isEmpty()) unwatchedFound.remove(scope) else unwatchedFound[scope] = inputs
                    }
                    changed
                }.map { file ->
                    logger.info(
                        "workspace pull: {} is not on disk as its module's analysis read it, and no watcher's event has said so",
                        file,
                    )
                    file.toURI().toString()
                }
        }

        /**
         * Whether a file event at [file] leaves the sources of [request], a running analysis, as it reads them.
         * The watcher reports a change after making it, so an analysis that has not read its sources yet will
         * read the changed files; the watcher's report of a folder the editor just created then cancels nothing.
         */
        private fun readsUnchanged(
            request: Request,
            file: File,
            root: File,
            overlays: Map<File, String>,
        ): Boolean =
            when (val read = request.sources) {
                SourceRead.Pending -> true
                SourceRead.Reading -> false
                is SourceRead.Read -> read.inputs != null && XdkFileChanges.unchanged(file, root, read.inputs, overlays)
            }

        /** Records on [request] what [capture] read, so a file event during the analysis is judged against it. */
        private fun <T> reading(
            request: Request,
            inputs: (T) -> XdkSources.Inputs?,
            capture: () -> T,
        ): T {
            request.sources = SourceRead.Reading
            return capture().also { request.sources = SourceRead.Read(inputs(it)) }
        }

        private fun sourceInputs(scope: String): XdkSources.Inputs? =
            completed[scope]?.sourceInputs
                ?: project.modules.values
                    .firstOrNull { it.uri == scope }
                    ?.let { builds[it.name]?.key?.sources }
                ?: diagnosticCache
                    .snapshot()
                    .builds[scope]
                    ?.key
                    ?.sources

        private fun inputScopes(uri: String): Set<String> {
            val file = XdkSources.file(uri)?.toPath()
            val known =
                project.modules.values
                    .map { it.uri }
                    .toSet() + requests.keys + completed.keys
            val sources =
                known.filter { scope ->
                    val root = XdkSources.file(scope)?.toPath()
                    if (root == null || file == null) {
                        scope == uri
                    } else {
                        val members = root.parent.resolve(root.fileName.toString().removeSuffix(".x"))
                        root.startsWith(file) || file.startsWith(members)
                    }
                }
            val resources =
                project.resourceScopes(uri).filter { scope ->
                    val inputs = sourceInputs(scope)
                    requests[scope]?.result?.isDone == false ||
                        inputs == null ||
                        inputs.resources.entries.isNotEmpty()
                }
            return (sources + resources).toSet()
        }

        fun inputWatchRoots(): Set<File> = synchronized(lifecycle) { project.inputWatchRoots() }

        override fun compileAsync(
            uri: String,
            content: String,
        ): CompletableFuture<CompilationResult> = compileAsync(uri, content, unchanged = false)

        /**
         * As [compileAsync]. A member of the graph whose [content] is [unchanged], its file's text on disk, as it opens with
         * it, retires nothing that read that file before, as the graph's queries and the analyses of the modules that
         * depend on its module did: its module's compile only replaces the one that read it from disk.
         */
        fun compileAsync(
            uri: String,
            content: String,
            unchanged: Boolean,
        ): CompletableFuture<CompilationResult> {
            if (isUncompiledLibraryDocument(uri)) {
                return CompletableFuture.completedFuture(CompilationResult.success(uri, emptyList()))
            }
            updateDocument(uri, content)
            val (request, submission) =
                synchronized(lifecycle) {
                    if (closed) return closedAdapter()
                    overlays[uri] = content
                    val scope = analysisScope(uri)
                    scopes[uri] = scope
                    // a library's copies never change, so one compile of it serves each of them while one is open
                    val shared =
                        requests[scope]?.takeIf {
                            XdkLibrarySources.isCopy(scope) && !it.result.isCancelled && !it.result.isCompletedExceptionally
                        }
                    val retire = !unchanged || project.scope(uri) == null
                    val submission = if (shared == null) submit(scope, uri, retire, adopt = !retire && reusesCompileOnOpen) else null
                    (shared ?: checkNotNull(submission).request) to submission
                }
            submission?.retired?.forEach { it.result.cancel(false) }
            submission?.obsoleteQueries?.forEach { it.result.cancel(false) }
            submission?.adopted?.let(request.result::complete)
            return if (XdkLibrarySources.isCopy(request.scope)) copyResult(request, uri) else request.result
        }

        /**
         * The result for the copy [uri] of [request], the compile that it shares with its library's other copies. The
         * server cancels a scope's previous result when another of its documents opens, which must not cancel the
         * compile; closing the last copy does ([closeDocumentAndRefresh]).
         */
        private fun copyResult(
            request: Request,
            uri: String,
        ): CompletableFuture<CompilationResult> {
            val result = CompletableFuture<CompilationResult>()
            request.result.whenComplete { _, failure ->
                val analysis = completed[request.scope]
                when {
                    failure == null && analysis != null ->
                        result.complete(
                            CompilationResult.withDiagnostics(
                                uri,
                                reported(uri, analysis.diagnostics),
                                analysis.document(uri)?.symbols.orEmpty(),
                                analysis.documentUris,
                            ),
                        )

                    failure == null || request.result.isCancelled -> result.cancel(false)

                    else -> result.completeExceptionally(failure)
                }
            }
            return result
        }

        /**
         * The analysis of the module that holds [uri], a file of the project that is not open, with its text on disk:
         * the module's current or pending one, as any member's compile analyzes the closed members from disk too, or
         * else a new one. That one changes no input, so it retires nothing. Null when [uri] is open, or not a file of
         * a configured or discovered module.
         */
        internal fun closedAnalysisAsync(uri: String): CompletableFuture<CompilationResult>? = closedAnalysis(uri)?.result

        /** As [closedAnalysisAsync], with the compile that it is the result of, which [answersClosed] judges. */
        internal fun closedAnalysis(uri: String): ClosedAnalysis? =
            synchronized(lifecycle) {
                if (closed || uri in overlays || isLibraryDocument(uri)) return null
                val file = XdkSources.file(uri)?.takeIf(File::isFile) ?: return null
                val scope = project.scope(file) ?: return null
                val request = requests[scope] ?: submit(scope, uri, retire = false).request
                ClosedAnalysis(request.result, request)
            }

        /**
         * The analysis of a closed file of the graph ([closedAnalysis]): the [result] of a compile of its module, the
         * [compile], which only the adapter reads.
         */
        class ClosedAnalysis internal constructor(
            val result: CompletableFuture<CompilationResult>,
            internal val compile: Any,
        )

        /**
         * Whether [analysis] still answers the closed file it is of: its compile, or the one that replaced it as a member
         * opened with its file's text ([Request.successor]), is its module's; not once a change retired it, or the release
         * of the module's last open document dropped it, as a query that it answered would read no analysis, or another.
         */
        internal fun answersClosed(analysis: ClosedAnalysis): Boolean =
            synchronized(lifecycle) { !isOvertaken(analysis.compile as Request) }

        /**
         * The analysis that answers for [analysis] now, as its compile was replaced as a member opened with its file's text:
         * the compile that replaced it ([Request.successor]); null once a change retired it.
         */
        internal fun answering(analysis: ClosedAnalysis): ClosedAnalysis? =
            synchronized(lifecycle) {
                current(analysis.compile as Request).takeUnless(::isStale)?.let { ClosedAnalysis(it.result, it) }
            }

        /** The analysis of the module of [uri], a document of the graph that is open, as its compile has it now. */
        internal fun openAnalysis(uri: String): ClosedAnalysis? =
            synchronized(lifecycle) {
                currentCompilation(uri)?.takeIf { project.scope(uri) != null }?.let { ClosedAnalysis(it.result, it) }
            }

        /** The module of the graph that holds [uri], or null when it is no file of the graph. */
        internal fun graphScope(uri: String): String? = synchronized(lifecycle) { project.scope(uri) }

        /**
         * Called under lifecycle. Queues a compile of [scope] for [uri], with the open documents of the modules it
         * builds; one that brings a new input, [retire], first retires the analyses that it affects. One that brings none
         * ends the compile of [scope] that it replaces, which, superseded, would never run nor end, and is its successor,
         * on which the queries on it go on.
         */
        private fun submit(
            scope: String,
            uri: String,
            retire: Boolean,
            adopt: Boolean = false,
        ): Submission {
            val sourceScopes = project.buildOrder(scope).mapTo(mutableSetOf(scope)) { it.uri }
            val overlayScopes = analysisScopes(overlays.keys)
            val request =
                Request(
                    scope,
                    uri,
                    // a library source's read-only copy compiles with its own text, whatever text an editor sends for it
                    overlays
                        .filterKeys { overlayScopes[it] in sourceScopes }
                        .mapValues { (uri, text) ->
                            if (XdkLibrarySources.isCopy(uri)) XdkLibrarySources.document(uri)?.text ?: text else text
                        },
                    dependencies,
                    project,
                    discovery.get().problem,
                    queueTrace,
                    ::runCompilation,
                    // only while the discovered graph is the one in use: a host's explicit modules have no duplicates
                    duplicateOf =
                        discovery
                            .get()
                            .takeUnless { it.explicit }
                            ?.duplicates
                            ?.get(scope)
                            .orEmpty(),
                )
            request.result.whenComplete { _, _ ->
                if (request.result.isCancelled) {
                    val obsolete =
                        synchronized(lifecycle) {
                            removeQueued(request)
                            if (requests.remove(scope, request)) {
                                completed.remove(scope)
                                retireQueries(scope)
                            } else {
                                emptyList()
                            }
                        }
                    obsolete.forEach { it.result.cancel(false) }
                }
            }
            val replaced = requests[scope]
            val (retired, obsoleteQueries) =
                if (retire) {
                    retireRequests(project.affected(scope))
                } else {
                    // a member's open with its file's text ends the compile it replaces, whose queries go on, on its successor
                    listOfNotNull(requests.remove(scope)?.also(::removeQueued)?.also { it.successor = request }) to emptyList()
                }
            requests[scope] = request
            if (adopt) {
                adopted(request, replaced)?.let { adopted ->
                    logger.info("compile: scope={} takes the compile it replaces, which read {} as it opens", scope, uri)
                    return Submission(request, retired, obsoleteQueries, adopted)
                }
            }
            scheduled[request] =
                schedule {
                    synchronized(lifecycle) {
                        if (scheduled.remove(request) != null && !isStale(request)) {
                            compiles.execute(request.task.ready())
                            if (!XdkLibrarySources.isCopy(scope)) yieldCopyCompiles()
                            yieldBackground()
                        }
                    }
                }
            return Submission(request = request, retired = retired, obsoleteQueries = obsoleteQueries)
        }

        /**
         * Called under lifecycle, as [request] replaces [replaced] for a member that opens with its file's text: when
         * [replaced] compiled the same graph and dependencies, and read that text and the module's other open documents as
         * they are, [request] takes its analysis, with the URI the editor names the member by, and the result that the
         * compile would give it, which the caller completes once it lets go of the lock; else null, and it compiles.
         */
        private fun adopted(
            request: Request,
            replaced: Request?,
        ): CompilationResult? {
            val uri = request.uri
            val analysis = completed[request.scope] ?: return null
            if (
                replaced == null ||
                replaced.result.let { !it.isDone || it.isCompletedExceptionally } ||
                replaced.problem != null ||
                replaced.project !== request.project ||
                replaced.dependencies !== request.dependencies ||
                replaced.duplicateOf != request.duplicateOf ||
                uri in replaced.overlays ||
                request.overlays - uri != replaced.overlays
            ) {
                return null
            }
            val file = XdkSources.file(uri) ?: return null
            val inputs = analysis.sourceInputs ?: return null
            if (inputs.text[file] != request.overlays[uri]) return null
            val read = inputs.aliases[file] ?: file.toURI().toString()
            val respelled = analysis.respelled(read, uri)
            completed[request.scope] = respelled
            request.sources = replaced.sources
            return CompilationResult.withDiagnostics(
                uri,
                reported(uri, respelled.diagnostics),
                respelled.document(uri)?.symbols.orEmpty(),
                respelled.documentUris,
            )
        }

        /**
         * Compiler-worker probe for a current open document. Results contain copied facts only; they
         * neither replace normal diagnostics nor install another module analysis. A newer cursor of the
         * same query kind in this document, or any edit in its module, invalidates the request.
         * Protocol consumers must also check their captured document version before publishing facts.
         */
        internal fun analyzeAtAsync(
            uri: String,
            position: Position,
        ): CompletableFuture<PartialSemanticModel?> = analyzeAtAsync(CursorKey(uri, CursorKind.PROBE), position)

        private fun analyzeAtAsync(
            key: CursorKey,
            position: Position,
        ): CompletableFuture<PartialSemanticModel?> {
            val uri = key.uri
            val (request, previous) =
                synchronized(lifecycle) {
                    if (closed) return closedAdapter()
                    val compilation = currentCompilation(uri) ?: return CompletableFuture.completedFuture(null)
                    if (uri !in compilation.overlays) return CompletableFuture.completedFuture(null)
                    val request =
                        CursorRequest(compilation, key, position, queueTrace, ::runCursorAnalysis)
                    request to replacePending(cursors, key, request)
                }
            previous?.result?.cancel(false)
            return request.result
        }

        /** Cursor query category used when coalescing work for the same document. */
        private enum class CursorKind {
            PROBE,
            COMPLETION,
            INLINE_COMPLETION,
            SIGNATURE,
        }

        /** Document and query category whose pending cursor request can supersede an older request. */
        private data class CursorKey(
            val uri: String,
            val kind: CursorKind,
        )

        /** Cancelable result and queued compiler work owned by a dependent query. */
        private sealed interface QueryWork {
            val result: CompletableFuture<*>
            val task: CompilerQueueTrace.Work
        }

        /** Query work tied to the compilation request whose snapshot it consumes. */
        private sealed interface QueryRequest : QueryWork {
            val compilation: Request
        }

        /**
         * Project-wide query categories with separate scheduling and cancellation identities. A [background] kind's query,
         * which the editor asks on its own, as the caret moves or the workspace changes, yields to the editor's other work
         * ([yieldBackground]).
         */
        private enum class ProjectQueryKind(
            val background: Boolean = false,
        ) {
            REFERENCES,
            CODE_LENSES(background = true),
            RENAME,
            RENAME_PROPOSAL,

            /** The compile that a rename's proof starts from, which prepareRename starts so that the rename finds it. */
            PREPARE_RENAME,
            FILE_RENAME,
            SYMBOLS,
            NAVIGATION,
            CODE_ACTIONS(background = true),

            /** Code actions that the user asked for ([CodeActionTrigger.INVOKED]), which the background queries yield to. */
            INVOKED_CODE_ACTIONS,

            /** The graph's compile that code actions prove against, made before a request waits for it ([prepareCodeActions]). */
            CODE_ACTION_BASE(background = true),
            COMPLETION_IMPORTS,
            DIAGNOSTICS(background = true),
        }

        /** Identity used to coalesce equivalent project queries without conflating distinct operations. */
        private data class ProjectQueryKey(
            val uri: String,
            val kind: ProjectQueryKind,
            val range: Range? = null,
            /**
             * A request's own identity: its query replaces no other, and no other replaces it, as a pull that a newer
             * one canceled would count as failed; it still shares one that is alike but for this ([projectQuery]).
             */
            val requestId: UUID? = null,
            /** The code action kinds asked for: a request for other kinds is another query, not this one's replacement. */
            val kinds: Set<CodeAction.CodeActionKind>? = null,
        )

        /**
         * Project query with captured dependencies and overlays, executed against those inputs on the
         * compiler worker. It answers what a request [asks] beyond its [key], as a position or a name; a request
         * that asks the same of the same inputs while it is pending shares it ([projectQuery]).
         */
        private class ProjectRequest<T>(
            val key: ProjectQueryKey,
            val asks: Any,
            val project: XdkProject,
            val dependencies: XdkDependencies,
            val overlays: Map<String, String>,
            trace: CompilerQueueTrace,
            work: (ProjectRequest<T>) -> Unit,
        ) : QueryWork {
            override val result = CompletableFuture<T>()
            override val task = trace.task("project-${key.kind}", key.uri, result) { work(this) }

            /** Under lifecycle: how many requests wait for its answer; the last one's cancellation ends it ([share]). */
            var waiting = 0

            /** Set, on a background query as it runs, by the editor's work that it must not keep waiting; see [yieldBackground]. */
            @Volatile
            var preempted = false
        }

        /** Cursor query and source position bound to one compilation request. */
        private class CursorRequest(
            override val compilation: Request,
            val key: CursorKey,
            val position: Position,
            trace: CompilerQueueTrace,
            work: (CursorRequest) -> Unit,
        ) : QueryRequest {
            val uri: String
                get() = key.uri

            override val result = CompletableFuture<PartialSemanticModel?>()
            override val task = trace.task("cursor-${key.kind}", uri, result) { work(this) }
        }

        /** Rename query bound to the compilation, module and position on which its proof depends. */
        private class RenameRequest(
            override val compilation: Request,
            val module: ModuleAnalysis,
            val uri: String,
            val position: Position,
            val name: String,
            trace: CompilerQueueTrace,
            work: (RenameRequest) -> Unit,
        ) : QueryRequest {
            override val result = CompletableFuture<WorkspaceEdit?>()
            override val task = trace.task("rename-proof", uri, result) { work(this) }
        }

        /**
         * Called under lifecycle; future callbacks must run after releasing it. The graph's queries that read [scope] go
         * too when it is a module of the graph; a document outside it, as an earlier case's file that the editor releases,
         * changes nothing that they read, and nor does a module outside the part of the graph that a query reads.
         */
        private fun retireQueries(scope: String): List<QueryWork> =
            (
                (cursors.values + renames.values)
                    .filter { it.compilation.scope == scope }
                    .onEach {
                        when (it) {
                            is CursorRequest -> cursors.remove(it.key, it)
                            is RenameRequest -> renames.remove(it.uri, it)
                        }
                        compiles.remove(it.task)
                    } +
                    if (project.modules.values.any { it.uri == scope }) {
                        retireProjectQueries { graph -> graph.modules.values.any { it.uri == scope } }
                    } else {
                        emptyList()
                    }
            ).also { if (it.isNotEmpty()) retirements++ }

        /**
         * Every graph query owns a complete configured snapshot of the graph it reads, all of it or the part that a rename
         * reaches, so a change of that graph retires it: the queries whose graph [reads] says the change reaches. A query
         * of part of the graph goes on through a change outside that part, as a rename through the release of a document
         * of another module, whose file a test or a user deleted minutes before.
         */
        private fun retireProjectQueries(reads: (XdkProject) -> Boolean = { true }): List<QueryWork> =
            projectQueries.values.filter { reads(it.project) }.also { retired ->
                retired.forEach {
                    projectQueries.remove(it.key, it)
                    compiles.remove(it.task)
                }
                navigationIndex.retire(project.modules.values.mapTo(hashSetOf()) { it.uri })
                if (retired.isNotEmpty()) retirements++
            }

        /**
         * The graph's answer to [query], on the compiler worker, or [unavailable] when the graph has none: discovery has a
         * problem, or [key]'s document is in no module of the graph. With [refusal], such a query fails instead, with what
         * it makes of discovery's problem, or of none when the document is in no module, as a rename tells its client why.
         * A request that [asks] what a pending query of [key] asks, of the same graph, libraries and documents, shares
         * that query's answer, as an editor and a client of its own ask a document's code lenses at once; one that asks
         * something else, or of other inputs, takes its place. By default a request asks something of its own. It asks
         * [graph], the whole graph unless the request needs less of it, as a rename does ([renameGraph]). A key with a
         * [ProjectQueryKey.requestId] takes no query's place, and shares a pending one whose key is alike but for that ID,
         * as the listings of the tests that IntelliJ asks for each open file at once share the workspace's diagnostics.
         */
        private fun <T> projectQuery(
            key: ProjectQueryKey,
            unavailable: T,
            refusal: ((problem: String?) -> Throwable)? = null,
            asks: Any = Any(),
            graph: () -> XdkProject = { project },
            query: (XdkProjectQueries) -> T,
        ): CompletableFuture<T> {
            val (answer, previous) =
                synchronized(lifecycle) {
                    if (closed) return closedAdapter()
                    val problem = discovery.get().problem
                    if (problem != null || project.scope(key.uri) == null) {
                        return refusal?.let { CompletableFuture.failedFuture(it(problem)) }
                            ?: CompletableFuture.completedFuture(unavailable)
                    }
                    val queried = graph()
                    val pending =
                        if (key.requestId == null) {
                            listOfNotNull(projectQueries[key])
                        } else {
                            projectQueries.values.filter { it.key.copy(requestId = key.requestId) == key }
                        }
                    @Suppress("UNCHECKED_CAST")
                    (
                        pending.firstOrNull {
                            it.waiting > 0 && !it.result.isDone && it.asks == asks && it.project === queried &&
                                it.dependencies === dependencies && it.overlays == overlays
                        } as ProjectRequest<T>?
                    )?.let { return share(it) }
                    val request =
                        ProjectRequest(key, asks, queried, dependencies, overlays.toMap(), queueTrace) { work: ProjectRequest<T> ->
                            fun superseded(): Boolean = projectQueries[key] !== work || work.result.isCancelled

                            // preempted, it stops, and runs again after the work that preempted it ([requeued])
                            fun stale(): Boolean = superseded() || work.preempted
                            var queries: XdkProjectQueries? = null
                            var yielded = false
                            val started = TimeSource.Monotonic.markNow()
                            val heapBefore = heapInUse()
                            try {
                                synchronized(lifecycle) { runningProject = work }
                                if (stale()) throw CancellationException()
                                val settings = discovery.get()
                                val result =
                                    try {
                                        query(
                                            XdkProjectQueries(
                                                work.project,
                                                work.overlays,
                                                work.dependencies,
                                                compiler::compileTree,
                                                ::stale,
                                                // the editors' documents as they are now, which a query's answer must
                                                // still be of, also of a document that closed since with its file's text
                                                liveOverlays = { synchronized(lifecycle) { overlays.toMap() } },
                                                discoverImports = !settings.explicit,
                                                diagnosticCache = diagnosticCache,
                                                navigationIndex = navigationIndex,
                                                actionCache = actionCache,
                                                discoveryFolders = settings.folders,
                                                discoveryExclusions = settings.exclusions,
                                                composite = settings.composite,
                                                compiling = work.task::compiling,
                                            ).also { queries = it },
                                        )
                                    } catch (_: IOException) {
                                        unavailable
                                    }
                                // a query that has finished answers, whatever work has come since to preempt it
                                synchronized(lifecycle) { if (superseded()) throw CancellationException() }
                                work.result.complete(result)
                            } catch (_: CancellationException) {
                                yielded = requeued(work)
                                if (!yielded) work.result.cancel(false)
                            } catch (failure: Exception) {
                                work.result.completeExceptionally(failure)
                            } catch (failure: Error) {
                                work.result.completeExceptionally(failure)
                                throw failure
                            } finally {
                                synchronized(lifecycle) { if (runningProject === work) runningProject = null }
                                if (!yielded) projectQueries.remove(key, work)
                                // a code action request's line is the server's, which knows how the request ended
                                val compiles = queries?.compiles ?: 0
                                val codeActions =
                                    key.kind == ProjectQueryKind.CODE_ACTIONS || key.kind == ProjectQueryKind.INVOKED_CODE_ACTIONS
                                if (compiles > 0 && !codeActions) {
                                    // the time and heap of a query, whose compiles of a whole graph can take a minute
                                    logger.info(
                                        "project query: kind={} uri={} outcome={} in {}: compiles={} in {}, heap {} -> {} of {}",
                                        key.kind.name.lowercase(),
                                        key.uri.substringAfterLast('/'),
                                        when {
                                            yielded -> "yielded"
                                            work.result.isCancelled -> "cancelled"
                                            work.result.isCompletedExceptionally -> "failed"
                                            else -> "completed"
                                        },
                                        started.elapsedNow().inSeconds(),
                                        compiles,
                                        queries?.compileTimes(),
                                        megabytes(heapBefore),
                                        megabytes(heapInUse()),
                                        megabytes(Runtime.getRuntime().maxMemory()),
                                    )
                                }
                            }
                        }
                    // its answer waits for the query's before the worker can end it
                    share(request) to replacePending(projectQueries, key, request)
                }
            previous?.result?.cancel(false)
            return answer
        }

        /**
         * Called under lifecycle: a request's own future of [request]'s answer, which another request that asks the same
         * of it can share. A request's cancellation, as the server's as the request ends, ends the query's work only once
         * none of the requests that share it waits for it.
         */
        private fun <T> share(request: ProjectRequest<T>): CompletableFuture<T> {
            request.waiting++
            val answer =
                object : CompletableFuture<T>() {
                    override fun cancel(mayInterruptIfRunning: Boolean): Boolean =
                        super.cancel(mayInterruptIfRunning).also { canceled ->
                            if (canceled && synchronized(lifecycle) { --request.waiting == 0 }) request.result.cancel(false)
                        }
                }
            request.result.whenComplete { value, failure ->
                if (failure == null) answer.complete(value) else answer.completeExceptionally(failure)
            }
            return answer
        }

        /**
         * The future for a request made after [close], such as one that a shutdown found waiting and that asks
         * again, as [testsAsync] does when [close] cancels the compile it waits for. It is answered RequestCancelled,
         * as are the requests that [close] cancels, rather than as an internal error.
         */
        private fun <T> closedAdapter(): CompletableFuture<T> =
            CompletableFuture.failedFuture(
                ResponseErrorException(
                    ResponseError(ResponseErrorCode.RequestCancelled, "The server is shutting down", null),
                ),
            )

        /**
         * The compilation request that a document query reads, or null when discovery failed or the
         * document has no module analysis. Call while holding [lifecycle].
         */
        private fun currentCompilation(uri: String): Request? = if (discovery.get().problem != null) null else requests[analysisScope(uri)]

        /**
         * Replace the pending query for [key] with [request] and queue its compiler work; cancelling
         * the request removes it again. Call while holding [lifecycle], and cancel the returned
         * previous query after releasing it.
         */
        private fun <K : Any, R : QueryWork> replacePending(
            pending: MutableMap<K, R>,
            key: K,
            request: R,
        ): R? {
            request.result.whenComplete { _, _ ->
                if (request.result.isCancelled) {
                    synchronized(lifecycle) {
                        pending.remove(key, request)
                        compiles.remove(request.task)
                    }
                }
            }
            val previous = pending.put(key, request)
            previous?.let { compiles.remove(it.task) }
            compiles.execute(request.task.ready())
            if (request is QueryRequest && !XdkLibrarySources.isCopy(request.compilation.scope)) yieldCopyCompiles()
            if (request is QueryRequest || (request is ProjectRequest<*> && !request.key.kind.background)) yieldBackground()
            return previous
        }

        /**
         * Called under lifecycle after queuing editor work for a project file. The adapter uses one
         * worker to compile modules and inspect their live structures. Editor work should not have
         * to wait for that worker to finish compiling a copy of an XDK module.
         *
         * A running compilation of a copy stops at the next cancellation check and is [requeued]
         * behind the editor work. Queued copies move behind it too. Project queries keep their
         * place in the queue.
         */
        private fun yieldCopyCompiles() {
            runningCopy?.takeUnless { it.preempted }?.let {
                it.preempted = true
                it.task.preempted()
            }
            requests.values
                .filter { XdkLibrarySources.isCopy(it.scope) && it.buildCancelled == null && compiles.remove(it.task) }
                .forEach { compiles.execute(it.task) }
        }

        /**
         * Called under lifecycle, after queuing the editor's work: a document's compile, a query of it, or a project query
         * that the user asked for. The background queries that the editor asks on its own, the workspace's diagnostics,
         * code actions as the caret moves and code lenses, would keep it waiting for as long as a compile of the whole
         * graph: one that runs stops at the compiler's next check for cancellation and runs again after it ([requeued]),
         * with the module compiles it finished, which the query caches keep; one that waits moves behind it.
         */
        private fun yieldBackground() {
            runningProject?.takeIf { it.key.kind.background && !it.preempted }?.let {
                it.preempted = true
                it.task.preempted()
            }
            projectQueries.values
                .filter { it.key.kind.background && compiles.remove(it.task) }
                .forEach { compiles.execute(it.task) }
        }

        /**
         * Called on the compiler worker when [work] stopped: queues it again, behind the work that preempted it, when
         * that is why it stopped, and says so; false when it is stale for good.
         */
        private fun requeued(work: ProjectRequest<*>): Boolean =
            synchronized(lifecycle) {
                if (!work.preempted || closed || projectQueries[work.key] !== work || work.result.isDone) return false
                work.preempted = false
                compiles.execute(work.task.requeued())
                logger.info(
                    "project query: kind={} uri={} yields to the editor's work, and runs after it",
                    work.key.kind.name
                        .lowercase(),
                    work.key.uri.substringAfterLast('/'),
                )
                true
            }

        /**
         * Called on the compiler worker when [request] stopped: queues it again, behind the work that preempted it, when
         * that is why it stopped, and says so; false when it is stale for good.
         */
        private fun requeued(request: Request): Boolean =
            synchronized(lifecycle) {
                if (!request.preempted || closed || requests[request.scope] !== request || request.result.isDone) return false
                request.preempted = false
                compiles.execute(request.task.requeued())
                logger.info("compile: scope={} yields to a project's work, and compiles after it", request.scope)
                true
            }

        private fun isStale(request: CursorRequest): Boolean =
            cursors[request.key] !== request ||
                request.result.isCancelled ||
                isOvertaken(request.compilation)

        /** The compile that answers the queries on [request] now: itself, or its [Request.successor]'s, as it was replaced. */
        private fun current(request: Request): Request = generateSequence(request) { it.successor }.last()

        /**
         * Whether a change of what [compilation] read overtakes the queries on it: neither it nor the compile that replaced
         * it as a member opened with its file's text ([current]) is its module's.
         */
        private fun isOvertaken(compilation: Request): Boolean = isStale(current(compilation))

        private fun runCursorAnalysis(request: CursorRequest) {
            try {
                if (isStale(request)) throw CancellationException()
                val source = Source(request.compilation.overlays.getValue(request.uri), request.uri)
                val errors = ErrorListener.cancellable(ErrorList()) { isStale(request) }
                val cursor = cursorPosition(source, request.position, errors)
                val facts =
                    cursor?.let {
                        val sources = captureSources(request.compilation) { isStale(request) }
                        val dependencies =
                            (
                                completed[request.compilation.scope]?.inputs
                                    ?: request.compilation.dependencies
                            ).open()
                        val model =
                            compiler
                                .analyzeCursor(source, sources, it, dependencies.repository, errors)
                                .semanticSnapshot(errors)
                        val syntax =
                            if (request.key.kind == CursorKind.COMPLETION) {
                                XdkSyntaxCompletions.complete(
                                    source.toRawString(),
                                    request.position,
                                    model.sites.singleOrNull()?.declarationNameType,
                                ) { isStale(request) }
                            } else {
                                emptyList()
                            }
                        model.withSyntaxCompletions(syntax)
                    }
                synchronized(lifecycle) {
                    if (isStale(request)) throw CancellationException()
                }
                request.result.complete(facts)
            } catch (_: CancellationException) {
                request.result.cancel(false)
            } catch (e: Exception) {
                request.result.completeExceptionally(e)
            } catch (e: Error) {
                request.result.completeExceptionally(e)
                throw e
            } finally {
                cursors.remove(request.key, request)
            }
        }

        private fun runCompilation(request: Request) {
            val copy = XdkLibrarySources.isCopy(request.scope)
            try {
                if (copy) synchronized(lifecycle) { runningCopy = request }
                if (isStale(request)) throw CancellationException()
                val started = TimeSource.Monotonic.markNow()
                val result = compileNow(request)
                synchronized(lifecycle) {
                    // a compile that has finished is kept, whatever work has come since to preempt it, and is done with that
                    if (isSuperseded(request)) throw CancellationException()
                    if (runningCopy === request) runningCopy = null
                    request.preempted = false
                    completed[request.scope] = result
                }
                logger.info(
                    "compile: scope={}, {} document(s), {} diagnostic(s), compiled in {}",
                    request.scope,
                    result.documents.size,
                    result.diagnostics.size,
                    started.elapsedNow(),
                )
                // Future callbacks may publish diagnostics; never invoke them under the adapter lock.
                request.result.complete(
                    CompilationResult.withDiagnostics(
                        request.uri,
                        reported(request.uri, result.diagnostics),
                        result.document(request.uri)?.symbols.orEmpty(),
                        result.documentUris,
                    ),
                )
            } catch (_: CancellationException) {
                if (!requeued(request)) request.result.cancel(false)
            } catch (e: Exception) {
                request.result.completeExceptionally(e)
            } catch (e: Error) {
                request.result.completeExceptionally(e)
                throw e
            } finally {
                if (copy) synchronized(lifecycle) { if (runningCopy === request) runningCopy = null }
            }
        }

        override fun getCachedResult(uri: String): CompilationResult? =
            analysis(uri)?.let { CompilationResult.withDiagnostics(uri, reported(uri, it.diagnostics), it.symbols) }

        /**
         * The diagnostics of [uri]'s compile that are reported: none of a library source's read-only copy, as a stack
         * frame or navigation opens it. It belongs to no project, so compiled on its own, which gives its outline, it
         * cannot resolve what its library gives it, such as a file include or the library's names.
         */
        private fun reported(
            uri: String,
            diagnostics: List<Diagnostic>,
        ): List<Diagnostic> {
            if (XdkLibrarySources.isCopy(uri)) return emptyList()
            val copies = diagnostics.mapTo(hashSetOf()) { it.location.uri }.filterTo(hashSetOf(), XdkLibrarySources::isCopy)
            return if (copies.isEmpty()) diagnostics else diagnostics.filterNot { it.location.uri in copies }
        }

        /**
         * Captured compilation inputs and scheduling state for one module analysis. Later workspace changes
         * create a new request rather than mutating these inputs.
         */
        private class Request(
            val scope: String,
            val uri: String,
            val overlays: Map<String, String>,
            val dependencies: XdkDependencies,
            val project: XdkProject,
            val problem: String?,
            trace: CompilerQueueTrace,
            work: (Request) -> Unit,
            /** An embedded build's compile: ends when the build is cancelled, never superseded by an edit. */
            val buildCancelled: (() -> Boolean)? = null,
            /** The roots of the other discovered modules that declare this scope's module name; see [Discovery.duplicates]. */
            val duplicateOf: List<String> = emptyList(),
        ) {
            val result = CompletableFuture<CompilationResult>()

            /** A build's compile runs inside the build's own queued task, so it registers no work of its own. */
            private val queued = if (buildCancelled == null) trace.task("compile", scope, result) { work(this) } else null

            /** The queued work of an editor compile. */
            val task: CompilerQueueTrace.Work get() = checkNotNull(queued) { "A build compile is never queued on its own" }

            /** How far this analysis has got in reading its sources; see [readsUnchanged]. */
            @Volatile
            var sources: SourceRead = SourceRead.Pending

            /** Set, on an XDK copy's compile, by a project's work that it must not keep waiting; see [yieldCopyCompiles]. */
            @Volatile
            var preempted = false

            /**
             * The compile that replaced this one as a member of the graph opened with its file's text, which reads what
             * this one reads: the queries on this one go on, on it ([current]).
             */
            @Volatile
            var successor: Request? = null
        }

        /** How far an analysis has got in reading its sources from disk and the editor's buffers. */
        private sealed interface SourceRead {
            /** Not read yet: it reads the files as they are after every file event received so far. */
            data object Pending : SourceRead

            /** Being read: a file may have been read before or after a change to it. */
            data object Reading : SourceRead

            /** Read; null when the analysis compiles only an open buffer. */
            data class Read(
                val inputs: XdkSources.Inputs?,
            ) : SourceRead
        }

        /** New compilation request together with the superseded work that must be retired. */
        private data class Submission(
            val request: Request,
            val retired: List<Request>,
            val obsoleteQueries: List<QueryWork>,
            /** The result of a compile that the request took over rather than compiled again ([adopted]); its caller completes it. */
            val adopted: CompilationResult? = null,
        )

        /** Says that other module files declare [request]'s module name, which keeps all of them out of the module graph. */
        private fun duplicateWarning(request: Request): Diagnostic =
            Diagnostic(
                // the document's own URI, as the editor names it, as the module's other diagnostics have it
                Location(request.uri, 0, 0, 0, 0),
                Diagnostic.Severity.WARNING,
                "Another module file declares this module's name too: " +
                    request.duplicateOf.joinToString { XdkSources.file(it)?.path ?: it } +
                    ". Neither is part of the workspace's module graph, so no module can import it; each is analyzed on its own.",
                Diagnostic.Codes.SOURCE_GRAPH,
                Diagnostic.SOURCE,
            )

        /** Installed atomically, so all member views always belong to the same compilation. */
        private data class ModuleAnalysis(
            val documents: Map<String, Analysis>,
            val diagnostics: List<Diagnostic>,
            val dependencies: Set<String>,
            val succeeded: Boolean,
            val dependencySources: Map<String, String>,
            val inputs: XdkDependencies,
            val artifact: XdkDependency? = null,
            /**
             * A copy of the documents' URIs, never the map's key set: that view holds the map, and so the documents, in
             * whatever keeps it, as the module build cache does ([CachedBuild]).
             */
            val documentUris: Set<String> = documents.keys.toSet(),
            val sourceInputs: XdkSources.Inputs? = null,
            val sourceTexts: Map<String, String> = emptyMap(),
            /** The module's callable entry methods, found on the compiler worker ([entryMethodsOf]). */
            val entryMethods: List<String> = emptyList(),
            /** The module's tests, found on the compiler worker ([XdkTests]); null when it has none. */
            val tests: XdkTest? = null,
        ) {
            /** This analysis with [extra] among its diagnostics. */
            fun withDiagnostic(extra: Diagnostic) = copy(diagnostics = diagnostics + extra)

            /**
             * This analysis with the URI [from], as its compile spelled a document's, spelled [to], as an editor that opens
             * the document with its file's text names it: a compile of the same text would differ in nothing else.
             */
            fun respelled(
                from: String,
                to: String,
            ): ModuleAnalysis {
                fun Location.spelled() = if (uri == from) copy(uri = to) else this

                fun Diagnostic.spelled() = copy(location = location.spelled())

                fun SymbolInfo.spelled(): SymbolInfo = copy(location = location.spelled(), children = children.map { it.spelled() })

                fun XdkTest.spelled(): XdkTest = copy(location = location?.spelled(), children = children.map { it.spelled() })
                return copy(
                    documents =
                        documents.entries.associate { (uri, analysis) ->
                            (if (uri == from) to else uri) to
                                analysis.copy(
                                    diagnostics = analysis.diagnostics.map { it.spelled() },
                                    symbols = analysis.symbols.map { it.spelled() },
                                )
                        },
                    diagnostics = diagnostics.map { it.spelled() },
                    documentUris = documentUris.mapTo(linkedSetOf()) { if (it == from) to else it },
                    sourceInputs =
                        sourceInputs?.let { inputs ->
                            XdkSources.file(to)?.let { file -> inputs.copy(aliases = inputs.aliases + (file to to)) } ?: inputs
                        },
                    tests = tests?.spelled(),
                )
            }

            private val semanticViews =
                documents
                    .mapNotNull { (uri, analysis) -> analysis.semantics?.let { uri to it } }
                    .toMap()
            val hierarchy = XdkHierarchy(semanticViews)
            val calls = XdkCalls(semanticViews)

            fun document(uri: String): Analysis? = documentUri(uri)?.let(documents::get)

            // a copy's ecstasy-library content is the copy's document
            private fun documentUri(uri: String): String? =
                uri.takeIf { it in documents }
                    ?: XdkLibrarySources.fileOf(uri)?.let { file ->
                        file.toURI().toString().takeIf { it in documents }
                            ?: documents.keys.firstOrNull { XdkSources.file(it) == file }
                    }

            fun types(
                uri: String,
                line: Int,
                column: Int,
            ): List<TypeHierarchyItem> = documentUri(uri)?.let { hierarchy.prepare(it, line, column) }.orEmpty()

            fun callables(
                uri: String,
                line: Int,
                column: Int,
            ): List<CallHierarchyItem> = documentUri(uri)?.let { calls.prepare(it, line, column) }.orEmpty()

            /** [item] as [calls] gave it: a client may hand it back with its own name of the document. */
            fun own(item: CallHierarchyItem): CallHierarchyItem = item.copy(uri = documentUri(item.uri) ?: item.uri)

            /** [item] as [hierarchy] gave it: a client may hand it back with its own name of the document. */
            fun own(item: TypeHierarchyItem): TypeHierarchyItem = item.copy(uri = documentUri(item.uri) ?: item.uri)

            fun sourceUri(name: String?): String? =
                documents.entries.firstOrNull { it.value.semantics?.sourceName == name }?.key
                    ?: dependencySources[name]
                    ?: XdkLibrarySources.sourceUri(name)
        }

        /**
         * Compiler output assembled for publication; the outline and semantic data may be absent after a failed
         * attempt. It keeps no syntax tree, which would keep the compile, with its copies of the libraries it links.
         */
        private data class Analysis(
            val diagnostics: List<Diagnostic> = emptyList(),
            val symbols: List<SymbolInfo> = emptyList(),
            val outline: XdkOutline? = null,
            val semantics: SemanticModel? = null,
        ) {
            /**
             * The module and the packages that [outermost], one of this document's outermost [symbols], is in: a module's
             * own name, as what it holds is in it; for a declaration of one of a module's other files, as its identity in
             * [semantics] names them, which the declaration's name, at the start of its range, finds. Null without one.
             */
            fun place(outermost: SymbolInfo): SemanticModel.Place? {
                if (outermost.kind == SymbolInfo.SymbolKind.MODULE) return SemanticModel.Place(outermost.name, emptyList())
                val model = semantics ?: return null
                val range =
                    with(outermost.location) {
                        SemanticModel.Range(SemanticModel.Position(startLine, startColumn), SemanticModel.Position(endLine, endColumn))
                    }
                return model.symbols
                    .filter { it.name == outermost.name && it.declarationSource == model.sourceName && it.place != null }
                    .filter { symbol -> symbol.declaration?.start?.let { it in range } == true }
                    .minByOrNull { requireNotNull(it.declaration).start }
                    ?.place
            }
        }

        private fun module(uri: String): ModuleAnalysis? = completed[analysisScope(uri)]

        private fun analysis(uri: String): Analysis? = module(uri)?.document(uri)

        /** Explicit source graph; changed inputs retire affected analyses and all pending attempts. */
        fun replaceSourceModules(modules: List<XdkSourceModule>): Set<String> = installSourceModules(modules, explicit = true).orEmpty()

        fun discoverSourceModules(): Set<String> {
            discovery.updateAndGet { it.copy(explicit = false) }
            return refreshDiscoveredSources()
        }

        /** The scopes that [modules] retire as the source graph; null when they are not [current], and so not installed. */
        private fun installSourceModules(
            modules: List<XdkSourceModule>,
            explicit: Boolean,
            force: Boolean = false,
            current: () -> Boolean = { true },
        ): Set<String>? {
            val replacement = XdkProject(modules)
            val (retired, probes) =
                synchronized(lifecycle) {
                    check(!closed) { "XDK adapter is closed" }
                    if (!current()) return null
                    val recovered = explicit && discovery.get().problem != null
                    val clearBuildArtifacts = discovery.get().buildModel
                    discovery.updateAndGet {
                        it.copy(
                            explicit = explicit,
                            buildModel = false,
                            composite = false,
                            problem = if (explicit) null else it.problem,
                            duplicates = if (explicit) emptyMap() else it.duplicates,
                        )
                    }
                    if (
                        !force &&
                        !recovered &&
                        !clearBuildArtifacts &&
                        project.sameConfiguration(replacement)
                    ) {
                        return emptySet()
                    }
                    replaceProject(
                        replacement,
                        if (clearBuildArtifacts) XdkDependencies(emptyList()) else dependencies,
                        force || recovered,
                    )
                }
            retired.forEach { it.result.cancel(false) }
            probes.forEach { it.result.cancel(false) }
            return replacement.orderedScopes(
                retired.flatMapTo(linkedSetOf()) { replacement.affected(it.scope) + it.scope },
            )
        }

        /** Called under lifecycle. Only successful analyses with unchanged inputs may survive. */
        private fun replaceProject(
            replacement: XdkProject,
            artifacts: XdkDependencies,
            force: Boolean = false,
        ): Pair<List<Request>, List<QueryWork>> {
            val previous = project
            val sources = project.changedModules(replacement)
            val binaries =
                (dependencies.modules.keys + artifacts.modules.keys).filter {
                    dependencies.modules[it]?.revision != artifacts.modules[it]?.revision
                }
            val changed = sources + binaries
            val retired =
                requests.values
                    .filter { request ->
                        val analysis = completed[request.scope]
                        force || !request.result.isDone || analysis?.succeeded != true ||
                            analysis.dependencies.any(changed::contains) ||
                            project.buildOrder(request.scope).any { it.name in changed } ||
                            replacement.buildOrder(request.scope).any { it.name in changed } ||
                            request.overlays.keys.any { project.scope(it) != replacement.scope(it) }
                    }.mapTo(linkedSetOf()) { it.scope }
            val replaced = project.replaced != replacement.replaced || project.gradleOnly != replacement.gradleOnly
            project = replacement
            dependencies = artifacts
            if (replaced) replacedLibrariesChanged()
            if (force) builds.clear() else builds.keys.removeAll { it in changed || it !in replacement.modules }
            // a new graph, also one that retires no analysis, is a new snapshot for each query of all of the graph, and for
            // each query of a part of it that the change reaches
            return retireRequests(retired).let { (requests, queries) ->
                requests to queries +
                    retireProjectQueries { graph ->
                        force || binaries.isNotEmpty() || graph === previous || replacement.reaches(sources, graph)
                    }
            }
        }

        /**
         * Called under lifecycle. Compiler-owned objects never enter the artifact cache. Retires the queries of [scopes]
         * ([retireQueries]), the graph's among them only when one of them is a module of the graph.
         */
        private fun retireRequests(scopes: Set<String>): Pair<List<Request>, List<QueryWork>> {
            val retired = scopes.mapNotNull { requests.remove(it) }
            scopes.forEach(completed::remove)
            retired.forEach(::removeQueued)
            if (retired.isNotEmpty()) retirements++
            return retired to scopes.flatMap(::retireQueries)
        }

        private fun removeQueued(request: Request) {
            scheduled.remove(request)?.cancel(false)
            compiles.remove(request.task)
        }

        /**
         * Atomically replace host-supplied artifacts and retire affected analyses/cursor probes. The
         * host must reanalyze the returned scopes to publish diagnostics for current document versions;
         * XtcLanguageServer.replaceCompilerDependencies performs that step under its lock. Failed and
         * pending attempts are conservatively retried because their import set is incomplete.
         */
        fun replaceDependencies(artifacts: List<XdkDependency>): Set<String> {
            val replacement = XdkDependencies(artifacts)
            val (retired, probes) =
                synchronized(lifecycle) {
                    check(!closed) { "XDK adapter is closed" }
                    discovery.updateAndGet { it.copy(buildModel = false) }
                    val changed =
                        (dependencies.modules.keys + replacement.modules.keys).filterTo(linkedSetOf()) {
                            dependencies.modules[it]?.revision != replacement.modules[it]?.revision
                        }
                    if (changed.isEmpty()) return emptySet()
                    dependencies = replacement
                    val retired =
                        requests.values.filter {
                            val analysis = completed[it.scope]
                            analysis == null ||
                                !analysis.succeeded ||
                                analysis.dependencies.any(changed::contains)
                        }
                    if (retired.isNotEmpty()) retirements++
                    val probes =
                        retired.flatMap { request ->
                            requests.remove(request.scope, request)
                            completed.remove(request.scope)
                            removeQueued(request)
                            retireQueries(request.scope)
                        } + retireProjectQueries()
                    retired to probes
                }
            retired.forEach { it.result.cancel(false) }
            probes.forEach { it.result.cancel(false) }
            return synchronized(lifecycle) {
                project.orderedScopes(retired.mapTo(linkedSetOf()) { it.scope })
            }
        }

        /**
         * Install one evaluated build snapshot; validation completes before either live input changes.
         */
        internal fun replaceBuildInputs(
            inputs: XdkBuildModel.Inputs,
            automatic: Boolean = false,
        ): Set<String> {
            val replacement = XdkProject(inputs.modules, inputs.xdks)
            val artifacts = XdkDependencies(inputs.binaries)
            val (retired, probes) =
                synchronized(lifecycle) {
                    check(!closed) { "XDK adapter is closed" }
                    discovery.updateAndGet {
                        it.copy(
                            explicit = !automatic,
                            buildModel = !automatic,
                            composite = inputs.composite && !automatic,
                            problem = null,
                            duplicates = emptyMap(),
                        )
                    }
                    if (
                        project.sameConfiguration(replacement) &&
                        dependencies.modules.mapValues { it.value.revision } ==
                        artifacts.modules.mapValues { it.value.revision }
                    ) {
                        return emptySet()
                    }
                    replaceProject(replacement, artifacts)
                }
            retired.forEach { it.result.cancel(false) }
            probes.forEach { it.result.cancel(false) }
            return replacement.orderedScopes(retired.mapTo(linkedSetOf()) { it.scope })
        }

        override fun closeDocument(uri: String) {
            closeDocumentAndRefresh(uri)
        }

        /**
         * Closing restores disk headers and returns exactly the scopes retired by that change. A member of the graph whose
         * text is [unchanged], its file's text on disk, as the caller found it, retires nothing: each analysis and graph
         * query that read its text reads the same of its file now, as VS Code's release of a document that no editor shows
         * leaves it. Its module's analysis serves the module's other open documents, and goes, with the memory it holds,
         * with the last of them, which retires nothing either; unless the caller [keep]s it for the queries of the
         * document that wait on it, as the analysis of the module's closed files, which [closedAnalysisAsync] answers.
         */
        fun closeDocumentAndRefresh(
            uri: String,
            unchanged: Boolean = false,
            keep: Boolean = false,
        ): Set<String> {
            // a copy's compile keeps its text until it closes, even when navigation has parsed it since it opened
            if (isUncompiledLibraryDocument(uri)) return emptySet()
            var dropped: Request? = null
            val (retired, obsoleteQueries) =
                synchronized(lifecycle) {
                    val scope = scopes.remove(uri) ?: analysisScope(uri)
                    overlays.remove(uri)
                    // a library's compile serves its other open copies, and goes, with the memory it holds, with the last
                    if (XdkLibrarySources.isCopy(scope) && scope in scopes.values) return emptySet()
                    if (unchanged && project.scope(uri) != null) {
                        dropped = closeUnchanged(scope, keep)
                        return@synchronized emptyList<Request>() to emptyList()
                    }
                    retireRequests(project.affected(scope)).also { retainBuilds() }
                }
            dropped?.result?.cancel(false)
            retired.forEach { it.result.cancel(false) }
            obsoleteQueries.forEach { it.result.cancel(false) }
            val (settings, previous) = synchronized(lifecycle) { discovery.get() to project }
            val file = XdkSources.file(uri)
            val disk =
                try {
                    file
                        ?.takeIf {
                            !settings.explicit &&
                                XdkWorkspaceDiscovery.includes(settings.folders, it, settings.exclusions) &&
                                it.isFile
                        }?.let(XdkSources::read)
                } catch (_: IOException) {
                    null
                }
            return refreshDocumentHeader(uri, disk, settings, previous, closing = true) +
                retired.map { it.scope }
        }

        /**
         * Called under lifecycle, as a member of [scope] closes unchanged: the module's compile, which the caller ends, once
         * no document of it is open, as [dropClosed] drops it; or, as the caller [keep]s it, null, and it stays as the
         * compile of the module's closed files, which [releaseClosed] lets go of.
         */
        private fun closeUnchanged(
            scope: String,
            keep: Boolean,
        ): Request? {
            if (!keep) return dropClosed(scope)
            if (scope !in scopes.values) requests[scope]?.let { kept[scope] = it }
            return null
        }

        /**
         * Called under lifecycle, as a member of [scope] closes unchanged: the module's analysis goes, with the memory it
         * holds, and its compile, which the caller ends, once no document of it is open; null while one is.
         */
        private fun dropClosed(scope: String): Request? {
            if (scope in scopes.values) return null
            completed.remove(scope)
            return requests.remove(scope)?.also(::removeQueued).also { retainBuilds() }
        }

        /**
         * Lets go of the analysis of [scope] that [closeDocumentAndRefresh] kept for the queries of its closed members,
         * once they have ended: the compile it kept goes as it would have as its last document closed, unless a document
         * of the module is open again, or another compile, which a later query asked for, has taken its place.
         */
        internal fun releaseClosed(scope: String) {
            val released =
                synchronized(lifecycle) {
                    kept.remove(scope)?.takeIf { scope !in scopes.values && requests.remove(scope, it) }?.also {
                        completed.remove(scope)
                        removeQueued(it)
                        retainBuilds()
                    }
                }
            released?.result?.cancel(false)
        }

        /**
         * Retires the analyses of the [changed] modules, whose sources changed on disk, that no open document has: as the
         * analysis of a module's closed files, which a query of one of them answers from ([closedAnalysisAsync]), read
         * their old text. The caller analyzes again the modules that a document has open; the graph's queries check their
         * sources as they end ([XdkProjectQueries.isCurrent]).
         */
        internal fun retireClosed(changed: Set<String>) {
            val retired =
                synchronized(lifecycle) {
                    changed.filter { it !in scopes.values }.mapNotNull(::dropClosed).also { if (it.isNotEmpty()) retirements++ }
                }
            retired.forEach { it.result.cancel(false) }
        }

        /** Called under lifecycle: keeps the module builds of the modules that a remaining analysis builds. */
        private fun retainBuilds() {
            builds.keys.retainAll(requests.keys.flatMap { project.buildOrder(it).map(XdkSourceModule::name) }.toSet())
        }

        override fun close() {
            val pending =
                synchronized(lifecycle) {
                    closed = true
                    val pending =
                        requests.values.map { it.result } +
                            cursors.values.map { it.result } +
                            renames.values.map { it.result } +
                            projectQueries.values.map { it.result } + libraryQueries.keys
                    requests.clear()
                    cursors.clear()
                    renames.clear()
                    kept.clear()
                    projectQueries.clear()
                    libraryQueries.clear()
                    diagnosticCache.clear()
                    navigationIndex.clear()
                    actionCache.clear()
                    overlays.clear()
                    scopes.clear()
                    completed.clear()
                    builds.clear()
                    scheduled.values.forEach { it.cancel(false) }
                    scheduled.clear()
                    debouncer.shutdownNow()
                    compiles.queue.clear()
                    compiles.shutdown()
                    pending
                }
            pending.forEach { it.cancel(false) }
            if (!compiles.awaitTermination(SHUTDOWN_SECONDS, TimeUnit.SECONDS)) compiles.shutdownNow()
        }

        private fun isStale(request: Request): Boolean = isSuperseded(request) || request.preempted

        /** Whether [request] is no longer wanted: preempted only, it is wanted after the work that preempted it. */
        private fun isSuperseded(request: Request): Boolean =
            request.buildCancelled?.invoke() ?: (requests[request.scope] !== request || request.result.isCancelled)

        private fun captureSources(
            request: Request,
            cancelled: () -> Boolean,
        ): XdkSources? =
            XdkSources
                .file(request.scope)
                ?.takeIf {
                    it.isFile ||
                        it != XdkSources.file(request.uri) ||
                        File(it.parentFile, it.nameWithoutExtension).isDirectory
                }?.let { root ->
                    val resources =
                        request.project.modules.values
                            .firstOrNull { it.root == root }
                            ?.resourceFiles
                    XdkSources.capture(root, request.overlays, resources, cancelled)
                }

        /** Exact source inputs and dependency revisions that determine whether a compiled module can be reused. */
        private data class BuildKey(
            val sources: XdkSources.Inputs,
            val dependencies: Map<String, String>,
        )

        /** Reusable build output and diagnostics indexed by the exact inputs that produced them. */
        private data class CachedBuild(
            val key: BuildKey,
            val artifact: XdkDependency?,
            val diagnostics: List<Diagnostic>,
            val documentUris: Set<String>,
        )

        /**
         * Capture the complete dependency closure before compiling any of it. Retain detached
         * dependency outputs; the target's analysis keeps its documents' outlines, and no tree.
         */
        private fun compileNow(request: Request): ModuleAnalysis {
            request.problem?.let {
                return unavailableProjectModule(request.uri, request.dependencies, Diagnostic.Codes.SOURCE_GRAPH, it)
            }
            val order = request.project.buildOrder(request.scope)
            if (order.isEmpty()) {
                val analysis =
                    compileOne(
                        request,
                        request.uri,
                        reading(request, { it?.inputs }) { captureSources(request) { isStale(request) } },
                        request.dependencies,
                    )
                return if (request.duplicateOf.isEmpty()) analysis else analysis.withDiagnostic(duplicateWarning(request))
            }
            val (target, kept) =
                compileClosure(request, order, { it.uri != request.scope }) { _, analysis, _, _ ->
                    analysis.diagnostics to analysis.documentUris
                }
            return target.copy(
                diagnostics = kept.flatMap { (diagnostics, _) -> diagnostics },
                dependencies = target.dependencies + order.map { it.name },
                documentUris = kept.flatMapTo(linkedSetOf()) { (_, documents) -> documents },
            )
        }

        /**
         * Compiles [order], a dependency-ordered closure, from one capture of its sources. A module whose
         * sources and dependency revisions exactly match an earlier compile is answered from that compile
         * when [reusable] allows it. [keep] takes what the caller keeps of each module's outcome, in order, so
         * dependency trees are released as the fold moves on.
         *
         * @return the last module's analysis, and what [keep] took of each module
         */
        private fun <T> compileClosure(
            request: Request,
            order: List<XdkSourceModule>,
            reusable: (XdkSourceModule) -> Boolean,
            keep: (module: XdkSourceModule, analysis: ModuleAnalysis, reused: Boolean, sources: XdkSources?) -> T,
        ): Pair<ModuleAnalysis, List<T>> {
            val captured = captureClosure(request, order)
            // A source-owned module must never fall back to an older host-supplied binary.
            val start = Closure<T>(request.dependencies.modules.filterKeys { it !in request.project.modules }, emptyList(), null)
            val done =
                order.fold(start) { closure, module ->
                    if (isStale(request)) throw CancellationException()
                    val sources = captured.getValue(module)
                    val (analysis, reused) = compileInClosure(request, module, sources, closure.artifacts, reusable)
                    Closure(
                        analysis.artifact?.let { closure.artifacts + (module.name to it) } ?: closure.artifacts,
                        closure.kept + keep(module, analysis, reused, sources.getOrNull()),
                        analysis,
                    )
                }
            return checkNotNull(done.last) { "An empty closure has no module to compile" } to done.kept
        }

        /** Captures the sources of every module of [order], a closure, before any of it compiles. */
        private fun captureClosure(
            request: Request,
            order: List<XdkSourceModule>,
        ): Map<XdkSourceModule, Result<XdkSources>> =
            reading(
                request,
                { reads ->
                    reads.entries
                        .firstOrNull { it.key.uri == request.scope }
                        ?.value
                        ?.getOrNull()
                        ?.inputs
                },
            ) {
                order.associateWith { module ->
                    try {
                        Result.success(
                            XdkSources.capture(module.root, request.overlays, module.resourceFiles) {
                                isStale(request)
                            },
                        )
                    } catch (failure: IOException) {
                        Result.failure(failure)
                    }
                }
            }

        /**
         * Compiles [order], a dependency-ordered closure, for an embedded build, as [compileClosure] does for an editor's
         * compile, but in one call of the embedding's module-set compile: each module compiles against what the modules
         * before it compiled to, in memory, and the embedding orders them by their imports. The server still decides each
         * module's turn as [compileInClosure] does: a module that lacks a declared dependency is skipped, one whose
         * sources and dependency revisions match an earlier compile is answered from it when [reusable] allows, and every
         * outcome is recorded for later reuse. A module whose sources cannot be read is not in the set; it reports why.
         *
         * @return what [keep] took of each module, in [order]
         */
        private fun <T> buildClosure(
            request: Request,
            order: List<XdkSourceModule>,
            reusable: (XdkSourceModule) -> Boolean,
            keep: (module: XdkSourceModule, analysis: ModuleAnalysis, reused: Boolean, sources: XdkSources?) -> T,
        ): List<T> {
            val captured = captureClosure(request, order)
            // a source-owned module must never fall back to an older host-supplied binary
            val artifacts = request.dependencies.modules.filterKeys { it !in request.project.modules }
            // a closure that earlier compiles of the same inputs answer whole needs no call, which would load every module's
            // sources before it plans any
            upToDate(request, order, captured, artifacts, reusable)?.let { answered ->
                return answered.map { (step, analysis) ->
                    recordStep(request, step, analysis)
                    keep(step.module, analysis, true, step.sources)
                }
            }
            return EmbeddedBuild(request, order, captured, artifacts, reusable, keep).compile()
        }

        /**
         * One embedded build's module-set call, as [buildClosure] describes it, and the planner of its modules' turns: the
         * source modules of [order] whose [captured] sources could be read, and what [keep] takes of each module.
         */
        private inner class EmbeddedBuild<T>(
            private val request: Request,
            private val order: List<XdkSourceModule>,
            private val captured: Map<XdkSourceModule, Result<XdkSources>>,
            // what the modules after each one compile against: the binary dependencies, then what each module compiled to
            private var artifacts: Map<String, XdkDependency>,
            private val reusable: (XdkSourceModule) -> Boolean,
            private val keep: (module: XdkSourceModule, analysis: ModuleAnalysis, reused: Boolean, sources: XdkSources?) -> T,
        ) : ModuleSet.Planner {
            private val kept = HashMap<String, T>()
            private val turns = IdentityHashMap<ModuleSet.SourceModule, BuildTurn>()
            private val planned = IdentityHashMap<ModuleSet.SourceModule, Planned>()

            /** Makes the call, and answers what [keep] took of each module, in [order]. */
            fun compile(): List<T> {
                // the binary dependencies, which every module of the set sees and may import, as in a compile of its own; Gradle
                // gives each source set only those of its own module path, which the server does not tell apart
                val binaryNames = artifacts.keys.toSet()
                val sourceModules =
                    order.mapNotNull { module ->
                        captured.getValue(module).getOrNull()?.let { sources ->
                            val heard = ErrorList()
                            // the call asks for a fresh replay of the captured sources, which it owns and drops with the module's
                            // group, and the server keeps the captured sources, from which it answers, and the compilation it is
                            // handed; each module sees the project modules of its configured closure, as Gradle's build of it
                            // does, and the binary dependencies
                            val visible = request.project.buildOrder(module.uri).mapTo(hashSetOf()) { it.name } + binaryNames
                            ModuleSet.SourceModule({ sources.freshCompilationInput() }, heard, ModuleSet.Visibility.only(visible)).also {
                                turns[it] = BuildTurn(module, sources, heard)
                            }
                        }
                    }

                val binaries = XdkDependencies(artifacts.values.toList()).open()
                val build =
                    compiler.compileSet(
                        request.scope,
                        ModuleSet(sourceModules, binaries.repository, ModuleSet.Options.DEFAULT),
                        this,
                    )
                // the server keeps no module where the embedding has none
                build.outcomes().forEach { outcome ->
                    val module = turns.getValue(outcome.sourceModule()).module
                    check(outcome.status().hasModule() || module.name !in artifacts) {
                        "The embedded build kept an artifact of ${module.name}, which ended ${outcome.status()}"
                    }
                }
                // the modules whose sources could not be read, which need nothing that was compiled
                order.filter { it.name !in kept }.forEach { module ->
                    val step = closureStep(request, module, captured.getValue(module), artifacts, reusable)
                    finish(step, checkNotNull(uncompiledAnalysis(step)) { "${module.name} was neither built nor unreadable" }, false)
                }
                return order.map { kept.getValue(it.name) }
            }

            // the client's cancel, or the server's close, cancels the call, whose modules that have not compiled then end
            // CANCELLED; an edit does not
            override fun cancelled() = isStale(request)

            override fun plan(turn: ModuleSet.Turn): ModuleSet.Plan {
                if (isStale(request)) throw CancellationException()
                val state = turns.getValue(turn.sourceModule())
                val step = closureStep(request, state.module, Result.success(state.sources), artifacts, reusable)
                planned[turn.sourceModule()] = Planned(step, TimeSource.Monotonic.markNow(), heapInUse())
                return when {
                    step.missing.isNotEmpty() -> ModuleSet.Plan.SKIP

                    step.cached != null ->
                        step.cached.artifact?.let { ModuleSet.Plan.reuse(it.bytes()) }
                            ?: ModuleSet.Plan.SKIP

                    else -> ModuleSet.Plan.COMPILE
                }
            }

            override fun finished(done: ModuleSet.Done) {
                val state = turns.getValue(done.outcome().sourceModule())
                // a module that the embedding skipped for a failed dependency was never planned, nor was one that
                // failed before its turn, as when its sources did not load or it imports a module it may not see
                val plan =
                    planned[done.outcome().sourceModule()]
                        ?: Planned(
                            closureStep(request, state.module, Result.success(state.sources), artifacts, reusable),
                            TimeSource.Monotonic.markNow(),
                            heapInUse(),
                        )
                val analysis = builtAnalysis(request, state, plan, done)
                finish(plan.step, analysis, done.outcome().status() == ModuleSetBuild.Status.REUSED)
            }

            private fun finish(
                step: ClosureStep,
                analysis: ModuleAnalysis,
                reused: Boolean,
            ) {
                recordStep(request, step, analysis)
                analysis.artifact?.let { artifacts = artifacts + (step.module.name to it) }
                kept[step.module.name] = keep(step.module, analysis, reused, step.sources)
            }
        }

        /**
         * The analysis of a module of an embedded build, as the embedding's outcome in [done] says, never an earlier
         * compile's in place of what the embedding did: what it compiled or failed to compile, the earlier compile it
         * reused, the dependencies whose failure skipped it, or the server's own skip of its [plan]'s step. Each module sees
         * only the project modules of its configured closure and the binary dependencies, which its source module says, so
         * an import of a project module that its configuration does not declare fails as Gradle's build does, and nothing it
         * links is outside its reuse key.
         */
        private fun builtAnalysis(
            request: Request,
            turn: BuildTurn,
            plan: Planned,
            done: ModuleSet.Done,
        ): ModuleAnalysis {
            val step = plan.step
            val outcome = done.outcome()
            return when (outcome.status()) {
                ModuleSetBuild.Status.COMPILED, ModuleSetBuild.Status.FAILED -> {
                    val built = checkNotNull(done.compilation()) { "The embedding compiled ${turn.module.name} without its compilation" }
                    analyzeCompiled(
                        request,
                        step.uri,
                        turn.sources,
                        step.inputs,
                        turn.module.name,
                        // the listener the compile logged to, which the semantic views' phase logs to as well and
                        // stops on once the request is stale, as compileOne's does: the embedding's own no longer
                        // asks the planner once it gave the module to finished(); and the file the embedding wrote
                        // the module to, which is the artifact
                        Compiled(
                            built,
                            turn.heard,
                            ErrorListener.cancellable(done.errs()) { isStale(request) },
                            step.inputs.open(),
                            plan.started,
                            plan.heapBefore,
                            outcome.file()?.bytes(),
                        ),
                    )
                }

                ModuleSetBuild.Status.REUSED ->
                    checkNotNull(
                        uncompiledAnalysis(step),
                    ) { "${turn.module.name} was reused without its earlier compile" }

                // its listener asks to stop only once the request is stale
                ModuleSetBuild.Status.CANCELLED -> throw CancellationException()

                ModuleSetBuild.Status.SKIPPED -> {
                    val failed = outcome.failedDependencies()
                    when {
                        // the server's own skip, from its plan: a lacking dependency, or an earlier compile's failure
                        failed.isEmpty() -> checkNotNull(uncompiledAnalysis(step)) { "${turn.module.name} was skipped unplanned" }

                        else -> {
                            val unavailable = step.missing.ifEmpty { failed.toList() }
                            unavailableProjectModule(
                                step.uri,
                                step.inputs,
                                Diagnostic.Codes.DEPENDENCY_FAILED,
                                "Dependencies unavailable: ${unavailable.joinToString()}",
                                turn.sources.documentUris,
                                structure = turn.sources,
                            )
                        }
                    }
                }
            }
        }

        /** A module's turn in an embedded build: its sources and the diagnostics heard of it. */
        private class BuildTurn(
            val module: XdkSourceModule,
            val sources: XdkSources,
            val heard: ErrorList,
        )

        /** What a module's plan in an embedded build found, its [step], and when and at what heap its compile started. */
        private class Planned(
            val step: ClosureStep,
            val started: TimeMark,
            val heapBefore: Long,
        )

        /**
         * The steps of a closure that earlier compiles of the same inputs answer whole, each with its analysis, when
         * [reusable] allows: every module's sources were read, it lacks no declared dependency, and its earlier compile
         * left an artifact, which the modules after it compile against; null if any module is to be compiled or skipped.
         */
        private fun upToDate(
            request: Request,
            order: List<XdkSourceModule>,
            captured: Map<XdkSourceModule, Result<XdkSources>>,
            artifacts: Map<String, XdkDependency>,
            reusable: (XdkSourceModule) -> Boolean,
        ): List<Pair<ClosureStep, ModuleAnalysis>>? {
            var known = artifacts
            return order.map { module ->
                val step = closureStep(request, module, captured.getValue(module), known, reusable)
                val analysis = step.cached?.takeIf { step.sources != null && step.missing.isEmpty() }?.let { uncompiledAnalysis(step) }
                val artifact = analysis?.artifact ?: return null
                known = known + (module.name to artifact)
                step to analysis
            }
        }

        /** A closure compiled so far: the artifacts its next modules compile against, what was kept, the last analysis. */
        private data class Closure<T>(
            val artifacts: Map<String, XdkDependency>,
            val kept: List<T>,
            val last: ModuleAnalysis?,
        )

        /**
         * Compiles [module] of a closure, from its [captured] sources, against the closure's [artifacts], or answers from
         * an earlier compile of the same inputs when [reusable] allows it, and records the outcome for later reuse.
         *
         * @return the module's analysis, and whether it was the earlier compile's
         */
        private fun compileInClosure(
            request: Request,
            module: XdkSourceModule,
            captured: Result<XdkSources>,
            artifacts: Map<String, XdkDependency>,
            reusable: (XdkSourceModule) -> Boolean,
        ): Pair<ModuleAnalysis, Boolean> {
            val step = closureStep(request, module, captured, artifacts, reusable)
            val analysis = uncompiledAnalysis(step) ?: compileOne(request, step.uri, step.sources, step.inputs, module.name)
            recordStep(request, step, analysis)
            return analysis to (step.cached != null)
        }

        /**
         * Where [module]'s turn in a closure starts: its sources' URI, the closure's [artifacts] it compiles against, the
         * declared dependencies it lacks, and the earlier compile of the same inputs that may answer it.
         */
        private class ClosureStep(
            val module: XdkSourceModule,
            val uri: String,
            val captured: Result<XdkSources>,
            val inputs: XdkDependencies,
            val missing: List<String>,
            val key: BuildKey?,
            val cached: CachedBuild?,
        ) {
            val sources: XdkSources? get() = captured.getOrNull()
        }

        private fun closureStep(
            request: Request,
            module: XdkSourceModule,
            captured: Result<XdkSources>,
            artifacts: Map<String, XdkDependency>,
            reusable: (XdkSourceModule) -> Boolean,
        ): ClosureStep {
            val closure = request.project.buildOrder(module.uri).mapTo(hashSetOf()) { it.name }
            val inputs =
                XdkDependencies(
                    artifacts.filterKeys { it !in request.project.modules || it in closure }.values.toList(),
                )
            val sources = captured.getOrNull()
            val uri = sources?.uri(module.root) ?: module.uri
            val missing =
                module.dependencies.filter { it !in artifacts && it !in XdkLibraries.moduleNames }
            val key =
                sources?.let {
                    BuildKey(it.inputs, inputs.modules.mapValues { (_, artifact) -> artifact.revision })
                }
            val cached =
                builds[module.name]?.takeIf {
                    key != null && it.key == key && reusable(module)
                }
            return ClosureStep(module, uri, captured, inputs, missing, key, cached)
        }

        /** The analysis of a [step] that compiles nothing: unreadable sources, a lacking dependency, or a matching earlier compile; else null. */
        private fun uncompiledAnalysis(step: ClosureStep): ModuleAnalysis? {
            val sources = step.sources
            return when {
                sources == null -> {
                    val reason = step.captured.exceptionOrNull()?.message
                    unavailableProjectModule(
                        step.uri,
                        step.inputs,
                        Diagnostic.Codes.SOURCE_UNAVAILABLE,
                        "Cannot read source for ${step.module.name}: $reason",
                    )
                }

                step.missing.isNotEmpty() -> {
                    unavailableProjectModule(
                        step.uri,
                        step.inputs,
                        Diagnostic.Codes.DEPENDENCY_FAILED,
                        "Dependencies unavailable: ${step.missing.joinToString()}",
                        sources.documentUris,
                        structure = sources,
                    )
                }

                step.cached != null -> {
                    ModuleAnalysis(
                        documents = emptyMap(),
                        diagnostics = step.cached.diagnostics,
                        dependencies = emptySet(),
                        succeeded = step.cached.artifact != null,
                        dependencySources = emptyMap(),
                        inputs = step.inputs,
                        artifact = step.cached.artifact,
                        documentUris = step.cached.documentUris,
                    )
                }

                else -> null
            }
        }

        /** Records the outcome of [step] for later reuse, unless the request is stale. */
        private fun recordStep(
            request: Request,
            step: ClosureStep,
            analysis: ModuleAnalysis,
        ) {
            synchronized(lifecycle) {
                if (isStale(request)) throw CancellationException()
                // what the closure read of the module, which the module's open with its file's text is judged against
                // ([opensUnchanged]): its sources, or nothing, as of a root that a move had not put in place yet, which its
                // consumer's analysis then compiled against no artifact of it
                builds[step.module.name] =
                    CachedBuild(
                        step.key ?: BuildKey(XdkSources.Inputs.NONE, step.inputs.modules.mapValues { (_, artifact) -> artifact.revision }),
                        analysis.artifact,
                        analysis.diagnostics,
                        analysis.documentUris,
                    )
            }
        }

        /**
         * A module that cannot be compiled reports only why. With readable [structure] it keeps syntax-only
         * views, outline, folding and selection, from parsing each source alone, which needs no dependency;
         * semantic views stay absent rather than guess at a module that did not compile.
         */
        private fun unavailableProjectModule(
            uri: String,
            inputs: XdkDependencies,
            code: String,
            message: String,
            documents: Set<String> = setOf(uri),
            structure: XdkSources? = null,
        ): ModuleAnalysis {
            val diagnostics = listOf(Diagnostic(Location(uri, 0, 0, 0, 0), Diagnostic.Severity.ERROR, message, code, Diagnostic.SOURCE))
            return ModuleAnalysis(
                documents = structure?.let { structuralViews(it, diagnostics) }.orEmpty(),
                diagnostics = diagnostics,
                dependencies = emptySet(),
                succeeded = false,
                dependencySources = emptyMap(),
                inputs = inputs,
                documentUris = documents,
            )
        }

        /** Parse errors are not reported: the module's own diagnostic already says why it was not compiled. */
        private fun structuralViews(
            sources: XdkSources,
            diagnostics: List<Diagnostic>,
        ): Map<String, Analysis> =
            sources.inputs.text.entries.associate { (file, text) ->
                val uri = sources.uri(file)
                val ast =
                    ExecutionTrace.api("Parser.parseSource(structure)", uri) {
                        runCatching { Parser(Source(text, file.path), ErrorList(MAX_STRUCTURE_ERRORS)).parseSource() }.getOrNull()
                    }
                uri to Analysis(diagnostics.filter { it.location.uri == uri }, XdkSymbols.of(uri, ast), ast?.let(XdkAst::outline))
            }

        /** Compile and copy all source views on the single worker. */
        private fun compileOne(
            request: Request,
            uri: String,
            sources: XdkSources?,
            inputs: XdkDependencies,
            moduleName: String? = null,
        ): ModuleAnalysis {
            val heard = ErrorList()
            val errs = ErrorListener.cancellable(heard) { isStale(request) }
            val source = Source(request.overlays[uri].orEmpty(), uri)
            val dependencies = inputs.open()
            val started = TimeSource.Monotonic.markNow()
            val heapBefore = heapInUse()
            val compilation =
                if (sources == null) {
                    compiler.compileSource(source, dependencies.repository, errs)
                } else {
                    compiler.compileTree(sources.freshCompilationInput(), dependencies.repository, errs)
                }
            return analyzeCompiled(
                request,
                uri,
                sources,
                inputs,
                moduleName,
                Compiled(compilation, heard, errs, dependencies, started, heapBefore),
            )
        }

        /**
         * What one module's compile produced, with what its analysis needs: the diagnostics heard, the listener that heard
         * them, the dependencies opened for it, when and at what heap it started, and for a module of an embedded build that
         * compiled, the bytes the build wrote it to.
         */
        private class Compiled(
            val compilation: EmbeddingSupport.Compilation,
            val heard: ErrorList,
            val errs: ErrorListener,
            val dependencies: XdkDependencies.Open,
            val started: TimeMark,
            val heapBefore: Long,
            val emitted: ByteArray? = null,
        )

        /** Copy all source views of a module's [compiled] compile on the single worker, as [compileOne] does once it compiled. */
        private fun analyzeCompiled(
            request: Request,
            uri: String,
            sources: XdkSources?,
            inputs: XdkDependencies,
            moduleName: String?,
            compiled: Compiled,
        ): ModuleAnalysis {
            val compilation = compiled.compilation
            val heard = compiled.heard
            val errs = compiled.errs
            val dependencies = compiled.dependencies
            val started = compiled.started
            val heapBefore = compiled.heapBefore
            val source = Source(request.overlays[uri].orEmpty(), uri)
            if (isStale(request)) throw CancellationException()
            if (sources != null && !sources.resourcesCurrent { isStale(request) }) {
                throw CancellationException()
            }
            val footprint =
                ExecutionTrace.api("EmbeddingSupport.footprint", request.uri) {
                    XdkLibraries.support.footprint(compilation)
                }
            logger.info(
                "compile: scope={} in {}, heap {} -> {} [{}]",
                request.scope,
                started.elapsedNow().inSeconds(),
                megabytes(heapBefore),
                megabytes(heapInUse()),
                footprint,
            )
            val roots =
                buildMap {
                    compilation.sourceTrees().forEach { putAll(XdkAst.rootsBySource(it)) }
                }
            val library = XdkLibrarySources.isCopy(request.scope)
            val semantics =
                compilation.compiledSemantics(
                    dependencies,
                    errs,
                    navigation = moduleName != null && !library,
                    library = library,
                    emitted = compiled.emitted,
                )
            val navigation = semantics.navigation
            val views = semantics.models
            val sourceUris = sources?.sourceUris ?: roots.keys.associateWith { it }
            val fallback = if (sources == null) source else Source("", sources.uri(sources.sourceFile))
            val declarations = XdkAst.declarationLocations(compilation.sourceTrees(), sourceUris)
            val diagnostics = heard.errors.map { it.toDiagnostic(fallback, sourceUris, declarations) }
            val documentUris = sources?.documentUris ?: setOf(uri)
            val moduleStructure = roots.values.firstNotNullOfOrNull(::moduleDeclaration)?.component as? ModuleStructure
            val entryMethods = moduleStructure?.let { entryMethodsOf(it, compilation.succeeded()) }.orEmpty()
            val tests =
                moduleStructure?.let { structure ->
                    ConstantPool.withPool(structure.constantPool).use { XdkTests.of(structure, compilation.sourceTrees(), declarations) }
                }
            val documents =
                documentUris.associateWith { uri ->
                    val sourceName = sourceUris.entries.firstOrNull { it.value == uri }?.key ?: uri
                    val ast = roots[sourceName]
                    Analysis(
                        diagnostics.filter { it.location.uri == uri },
                        XdkSymbols.of(uri, ast),
                        ast?.let(XdkAst::outline),
                        views.firstOrNull { it.sourceName == sourceName },
                    )
                }
            val dependencySources =
                dependencies.declarations.values
                    .mapNotNull { declaration ->
                        val name = declaration.location.sourceName ?: return@mapNotNull null
                        val uri = XdkSources.sourceUri(name)
                        uri?.let { name to it }
                    }.toMap()
            val artifact = semantics.artifact?.takeIf { moduleName != null }
            if (artifact != null && artifact.module != moduleName) {
                return unavailableProjectModule(
                    uri,
                    inputs,
                    Diagnostic.Codes.PROJECT_MODULE,
                    "Expected module $moduleName, found ${artifact.module}",
                    documentUris,
                )
            }
            if (navigation != null && artifact != null && sources != null) {
                synchronized(lifecycle) {
                    if (isStale(request)) throw CancellationException()
                    navigationIndex.record(
                        request.project.modules
                            .getValue(artifact.module)
                            .uri,
                        XdkNavigationIndex.Build(
                            XdkNavigationIndex.Key(
                                artifact.module,
                                sources.inputs.unaliased(),
                                inputs.modules.mapValues { it.value.revision },
                            ),
                            navigation,
                            artifact,
                        ),
                    )
                }
            }
            return ModuleAnalysis(
                documents = documents,
                diagnostics = diagnostics,
                dependencies =
                    compilation
                        .file()
                        ?.moduleIds()
                        ?.mapTo(linkedSetOf()) { it.name }
                        .orEmpty(),
                succeeded = compilation.succeeded(),
                dependencySources = dependencySources,
                inputs = inputs,
                artifact = artifact,
                sourceInputs = sources?.inputs,
                sourceTexts =
                    sources
                        ?.inputs
                        ?.text
                        ?.entries
                        ?.associate { (file, text) -> file.path to text }
                        ?: mapOf(uri to request.overlays.getValue(uri)),
                entryMethods = entryMethods,
                tests = tests,
            )
        }

        /**
         * Entry methods the runner can call in [module]: a `run` method, not a function, with at most one
         * required parameter. A module that [compiled] is asked through its type, which includes the methods
         * its annotations contribute, as the runner finds them; one that did not offers the `run` it declares,
         * so its run reports why it cannot start. Runs on the compiler worker, which owns the module's
         * structures.
         */
        private fun entryMethodsOf(
            module: ModuleStructure,
            compiled: Boolean,
        ): List<String> {
            val runs =
                if (compiled) {
                    ConstantPool.withPool(module.constantPool).use {
                        val info =
                            ExecutionTrace.api("TypeConstant.ensureTypeInfo(entry-methods)") {
                                module.identityConstant.type.ensureTypeInfo(ErrorList())
                            }
                        info.findMethods("run", -1, TypeInfo.MethodKind.Method).mapNotNull { info.getMethodById(it)?.head?.methodStructure }
                    }
                } else {
                    (module.getChild("run") as? MultiMethodStructure)?.methods().orEmpty()
                }
            return if (runs.any { !it.isFunction && it.requiredParamCount <= 1 }) listOf("run") else emptyList()
        }

        // ----- what the tree can answer --------------------------------------------------------------

        override fun findSymbolAt(
            uri: String,
            line: Int,
            column: Int,
        ): SymbolInfo? = XdkSymbols.at(analysis(uri)?.symbols ?: emptyList(), line, column)

        /** The resolved occurrence and its inferred type, including flow-sensitive narrowing. */
        override fun getHoverInfo(
            uri: String,
            line: Int,
            column: Int,
        ): String? {
            val model = analysis(uri)?.semantics
            val hover = model?.let { XdkPresentation.hover(it, line, column) }
            // a library source's compile on its own may resolve nothing; its library's binary declares what is there
            if (hover == null && isLibraryDocument(uri)) {
                val attached = synchronized(lifecycle) { dependencies }
                return libraryQuery("library-hover", uri) {
                    XdkLibrarySources.hover(uri, line, column) ?: attached.hover(uri, line, column)
                }.join()
            }
            if (hover == null && model?.status != SemanticModel.Status.COMPLETE) {
                val partial = analyzeAtAsync(uri, Position(line, column + 1)).join()
                val site = partial?.sites?.singleOrNull()
                val prefix = site?.memberPrefix
                val text = currentText(uri)?.lineSequence()?.elementAtOrNull(line)
                if (
                    partial != null &&
                    prefix != null &&
                    text != null &&
                    prefix.range.end.column <= text.length
                ) {
                    val written = text.substring(prefix.range.start.column, prefix.range.end.column)
                    site.formals
                        .singleOrNull { it.name == written }
                        ?.let {
                            return "```xtc\n${XdkCursorQueries.formalDetail(partial, it)}\n```"
                        }
                }
            }
            return hover
        }

        /** Highlight only occurrences of the resolved target, including its declaration when known. */
        override fun getDocumentHighlights(
            uri: String,
            line: Int,
            column: Int,
        ): List<DocumentHighlight> {
            val model = analysis(uri)?.semantics ?: return emptyList()
            val symbol = model.symbolAt(line, column) ?: return emptyList()
            return model.occurrences
                .filter { it.symbol == symbol.id }
                .map {
                    val kind =
                        when (it.usage) {
                            SemanticModel.Usage.READ -> DocumentHighlight.HighlightKind.READ

                            SemanticModel.Usage.WRITE,
                            SemanticModel.Usage.READ_WRITE,
                            -> DocumentHighlight.HighlightKind.WRITE

                            null -> DocumentHighlight.HighlightKind.TEXT
                        }
                    DocumentHighlight(it.range.toRange(), kind)
                }
        }

        override fun getSemanticTokens(uri: String): SemanticTokens? =
            analysis(uri)?.semantics?.let {
                XdkPresentation.tokens(it, XdkLexical.tokens(currentText(uri).orEmpty()))
            }

        private fun currentText(uri: String): String? = analysis(uri)?.outline?.text ?: synchronized(lifecycle) { overlays[uri] }

        override fun formatDocument(
            uri: String,
            content: String,
            options: FormattingOptions,
        ): List<TextEdit> =
            if (isLibraryDocument(uri)) {
                emptyList()
            } else {
                XdkLexical.formatDocument(content, EditorConfig.formatting(uri, options, editorFormattingConfig)).edits
            }

        override fun formatRange(
            uri: String,
            content: String,
            range: Range,
            options: FormattingOptions,
        ): List<TextEdit> =
            if (isLibraryDocument(uri)) {
                emptyList()
            } else {
                val formatting = EditorConfig.formatting(uri, options, editorFormattingConfig)
                val edits = XdkLexical.format(content, formatting.config, formatting.options, range)
                FormatterTags.kept(formatting.config, { XdkLexical.commentsOf(content) }, edits)
            }

        /**
         * Re-indents the line being typed. Its trailing whitespace is kept, as the cursor is there (such as
         * after a comment continuation's `// `). After Enter, a blank new line gets the indentation of the
         * code that will be typed on it, rather than keeping or losing whatever the editor guessed.
         */
        override fun onTypeFormatting(
            uri: String,
            line: Int,
            column: Int,
            ch: String,
            options: FormattingOptions,
        ): List<TextEdit> =
            // the text as last sent, not as last analyzed: the request does not wait for the analysis of a change
            (synchronized(lifecycle) { overlays[uri] } ?: currentText(uri))
                ?.let { text ->
                    val formatting = EditorConfig.formatting(uri, options, editorFormattingConfig)
                    val config = formatting.config
                    val typing = formatting.options.copy(trimTrailingWhitespace = false)
                    val current = text.lines().getOrNull(line) ?: return@let emptyList()
                    val edits =
                        if (ch == "\n" && current.isBlank()) {
                            XdkLexical
                                .blankLineIndentation(text, line, config, typing)
                                ?.takeIf { it != current }
                                ?.let { listOf(TextEdit(Range(Position(line, 0), Position(line, current.length)), it)) }
                                .orEmpty()
                        } else {
                            XdkLexical.format(
                                text,
                                config,
                                typing,
                                Range(Position(line, 0), Position(line, current.length)),
                                wrapLines = false,
                            )
                        }
                    FormatterTags.kept(config, { XdkLexical.commentsOf(text) }, edits)
                }.orEmpty()

        override fun getDocumentLinks(
            uri: String,
            content: String,
        ): List<DocumentLink> {
            val module = module(uri)
            val document = module?.document(uri)
            val links =
                document
                    ?.takeIf { it.outline?.text == content }
                    ?.semantics
                    ?.sourceLinks
                    .orEmpty()
                    .mapNotNull { link ->
                        module?.sourceUri(link.target.sourceName)?.let { target ->
                            DocumentLink(link.range.toRange(), target, "Open imported source")
                        }
                    }
            return (XdkLexical.links(content) + links).distinctBy { it.range }.sortedBy { it.range.start.line }
        }

        override fun getCodeLenses(uri: String): List<CodeLens> = getCodeLensesAsync(uri, true).join()

        override fun getCodeLensesAsync(
            uri: String,
            references: Boolean,
        ): CompletableFuture<List<CodeLens>> {
            val run = runLenses(uri)
            return if (references && hasProject(uri) && !isLibraryDocument(uri)) {
                projectQuery(ProjectQueryKey(uri, ProjectQueryKind.CODE_LENSES), emptyList(), asks = run) {
                    run + it.referenceLenses(uri)
                }
            } else {
                CompletableFuture.completedFuture(run)
            }
        }

        /** Only modules with a callable entry point get a Run lens. */
        private fun runLenses(uri: String): List<CodeLens> =
            analysis(uri)
                ?.symbols
                .orEmpty()
                .filter { it.kind == SymbolInfo.SymbolKind.MODULE }
                .filter { entryMethods(uri).isNotEmpty() }
                .map { symbol ->
                    val at = symbol.location
                    CodeLens(
                        Range(
                            Position(at.startLine, at.startColumn),
                            Position(at.endLine, at.endColumn),
                        ),
                        CodeLensCommand(
                            "▶ Run ${symbol.name}",
                            "xtc.runModule",
                            listOf(uri, symbol.name),
                        ),
                    )
                }

        override fun getLinkedEditingRanges(
            uri: String,
            line: Int,
            column: Int,
        ): LinkedEditingRanges? {
            if (isLibraryDocument(uri)) return null
            val model =
                analysis(uri)?.semantics?.takeIf { it.status == SemanticModel.Status.COMPLETE }
                    ?: return null

            fun linkedAt(at: Int): LinkedEditingRanges? {
                model.importAt(line, at)?.let { alias ->
                    val ranges = (listOf(alias.declaration) + alias.uses).distinct().sortedBy { it.start }
                    return ranges.takeIf { it.size > 1 }?.let { LinkedEditingRanges(it.map { range -> range.toRange() }) }
                }
                val symbol =
                    model.symbolAt(line, at)?.takeIf {
                        // Lambda arguments are positional and their names are local to this source.
                        // Method parameters have callable slots and may have named callers elsewhere;
                        // those require the complete graph rename operation, even for private methods.
                        it.renameable && it.declarationSource == model.sourceName &&
                            (
                                it.kind == SemanticModel.SymbolKind.VARIABLE ||
                                    (it.kind == SemanticModel.SymbolKind.PARAMETER && it.id !in model.parameters)
                            )
                    } ?: return null
                val ranges =
                    model.occurrences
                        .filter { it.symbol == symbol.id && it.name == symbol.name }
                        .map { it.range.toRange() }
                        .distinct()
                        .sortedWith(compareBy({ it.start.line }, { it.start.column }))
                return ranges.takeIf { it.size > 1 }?.let { LinkedEditingRanges(it) }
            }
            // Editors ask at the caret, which is usually just after the name being typed. Ranges are half-open,
            // so the name which ends at the position links when no name contains it.
            return linkedAt(column) ?: column.takeIf { it > 0 }?.let { linkedAt(it - 1) }
        }

        override fun getInlayHints(
            uri: String,
            range: Range,
        ): List<InlayHint> = analysis(uri)?.semantics?.let { XdkPresentation.hints(it, range) }.orEmpty()

        override fun getInlineValues(
            uri: String,
            range: Range,
            stopped: Position,
        ): List<InlineValue> = analysis(uri)?.semantics?.let { XdkPresentation.inlineValues(it, range, stopped) }.orEmpty()

        /**
         * Blocks and declarations that span more than one line, the comments that do, and runs of imports.
         * An editor offers a fold per region, so a region per expression would be noise rather than help;
         * and one that takes its folds from the server, as VS Code does, folds nothing else.
         */
        override fun getFoldingRanges(uri: String): List<FoldingRange> = analysis(uri)?.outline?.foldingRanges().orEmpty()

        /**
         * Expanding a selection walks out through the tree, which is exactly what the parent chain of
         * the innermost node containing the cursor is.
         */
        override fun getSelectionRanges(
            uri: String,
            positions: List<Position>,
        ): List<SelectionRange> {
            val outline = analysis(uri)?.outline
            return positions.map { position ->
                outline?.chainAt(position.line, position.column).orEmpty().distinct().fold(null as SelectionRange?) {
                    parent,
                    range,
                    ->
                    SelectionRange(range, parent)
                } ?: SelectionRange(Range(position, position))
            }
        }

        /** Compile the discovered/configured graph on the worker, including unopened modules. */
        override fun findWorkspaceSymbols(query: String): List<SymbolInfo> {
            val root = synchronized(lifecycle) { project.buildOrder().firstOrNull()?.uri }
            return if (root == null) {
                val asked = SymbolQuery(query)
                awaitCompiles()
                completed.values
                    .flatMap { it.documents.values }
                    .flatMap { document ->
                        document.symbols.flatMap { outermost ->
                            val place = document.place(outermost)
                            contained(listOf(outermost), place?.containers.orEmpty()).mapNotNull { (symbol, containers) ->
                                // a module is in none, and its declarations are in it, not in a container of its name
                                val home = place?.module.takeUnless { symbol.kind == SymbolInfo.SymbolKind.MODULE }
                                symbol.within(home, containers).takeIf {
                                    query.isBlank() || asked.matches(symbol.name) { listOfNotNull(home) + containers }
                                }
                            }
                        }
                    }
            } else {
                projectQuery(ProjectQueryKey(root, ProjectQueryKind.SYMBOLS), emptyList(), asks = query) {
                    it.symbols(query)
                }.join()
            }
        }

        /**
         * Waits for the open files that compile, and for the compiles that replace those as it waits: a file that compiles
         * again, as after a save, has no analysis until then. A compile that fails leaves out its own file's analysis, not
         * the others'. An XDK source's read-only copy, whose compile yields to other work, is not waited for.
         */
        private fun awaitCompiles() {
            while (true) {
                val running =
                    synchronized(lifecycle) {
                        requests.values.filterNot { it.result.isDone || XdkLibrarySources.isCopy(it.scope) }.map { it.result }
                    }
                if (running.isEmpty()) return
                CompletableFuture.allOf(*running.toTypedArray()).exceptionally { null }.join()
            }
        }

        /**
         * The libraries' declarations named like [query]: the dependencies' attached sources' first, then the bundled
         * libraries', but those that the workspace's own modules replace, whose declarations the workspace's are, each the
         * closest matches first, at most [XdkLibrarySources.SYMBOL_LIMIT] of them all, unless [all] are asked for. None for a
         * query shorter than [XdkLibrarySources.SYMBOL_QUERY], which would take most of the libraries' declarations: Go to
         * Symbol asks with each letter typed, and needs no library's for the first.
         */
        override fun findLibrarySymbols(
            query: String,
            all: Boolean,
        ): List<SymbolInfo> {
            if (query.length < XdkLibrarySources.SYMBOL_QUERY) return emptyList()
            val (replaced, artifacts) = synchronized(lifecycle) { project.replaced to dependencies.modules.values.toList() }
            val asked = SymbolQuery(query)
            val limit = if (all) Int.MAX_VALUE else XdkLibrarySources.SYMBOL_LIMIT
            val attached =
                artifacts
                    .asSequence()
                    .flatMap { it.symbols(asked) }
                    .sortedWith(compareBy({ matchRank(it.name, asked.name) }, { it.name }, { it.location.uri }))
                    .take(limit)
                    .toList()
            return attached + XdkLibrarySources.symbols(query, limit - attached.size, replaced)
        }

        /**
         * What keeps discovered sources from being compiled: the [problem] of the graph, as an import cycle, with which none
         * of it is, the module files that declare one name ([duplicates]), each group of which is left out of the graph, and
         * the sources in no module of the graph ([unowned]), as one in the wrong folder is, unless the graph has a problem.
         */
        internal data class Uncompiled(
            val problem: String?,
            val duplicates: List<List<String>>,
            val unowned: List<String>,
        )

        internal fun uncompiled(): Uncompiled {
            val found = discovery.get()
            val roots =
                synchronized(lifecycle) { project.modules.values.map { it.root } } + found.duplicates.keys.mapNotNull(XdkSources::file)
            return Uncompiled(
                found.problem,
                found.duplicates.map { (root, others) -> (others + root).sorted() }.distinct(),
                if (found.problem == null) found.catalog.unowned(roots.toSet()).map { it.toURI().toString() } else emptyList(),
            )
        }

        /** [XdkProjectQueries.foundSymbols] over the discovered graph; cancelled when it has a problem ([uncompiled]). */
        internal fun foundSymbolsAsync(query: String): CompletableFuture<Found<SymbolInfo>> =
            found(ProjectQueryKind.SYMBOLS, query) { it.foundSymbols(query) }

        /** [XdkProjectQueries.foundUses] over the discovered graph; cancelled when it has a problem ([uncompiled]). */
        internal fun foundUsesAsync(
            uri: String,
            line: Int,
            column: Int,
        ): CompletableFuture<Found<Location>> {
            val roots = synchronized(lifecycle) { project.modules.values.map { it.root } }
            val incomplete = discovery.get().catalog.incomplete(roots.toSet())
            return found(ProjectQueryKind.REFERENCES, Triple(uri, line, column)) { it.foundUses(uri, line, column, incomplete) }
        }

        /** What [query] finds in the graph, for [asks]; each request gets its answer, as none takes another's place. */
        private fun <T> found(
            kind: ProjectQueryKind,
            asks: Any,
            query: (XdkProjectQueries) -> Found<T>,
        ): CompletableFuture<Found<T>> {
            val modules = synchronized(lifecycle) { project.buildOrder() }
            val root = modules.firstOrNull()?.uri ?: return CompletableFuture.completedFuture(Found(emptyList()))
            return projectQuery(
                ProjectQueryKey(root, kind, requestId = UUID.randomUUID()),
                // sources that can't be read leave every module unasked
                Found(emptyList(), modules.map { it.name }),
                refusal = { CancellationException(it) },
                // apart from what an editor asks of the same kind, whose answer has another shape
                asks = Found::class to asks,
                query = query,
            )
        }

        /**
         * Detached current diagnostics for every configured/discovered root, including closed files. The requests that
         * come while a compile of the same inputs is pending share its job, which asks nothing beyond the graph.
         */
        fun workspaceDiagnosticsAsync(): CompletableFuture<List<CompilationResult>> {
            val root =
                synchronized(lifecycle) { project.buildOrder().firstOrNull()?.uri }
                    ?: return CompletableFuture.completedFuture(emptyList())
            reportedDiagnostics(root)?.let { return CompletableFuture.completedFuture(it) }
            return projectQuery(
                ProjectQueryKey(root, ProjectQueryKind.DIAGNOSTICS, requestId = UUID.randomUUID()),
                emptyList(),
                asks = Unit,
            ) {
                it.diagnostics()
            }
        }

        /**
         * The graph's diagnostics as last reported, when its sources, overlays and dependencies are those they were
         * made from, or null. An idle client pulls them again and again, and each pull reads the graph's files again,
         * for a change that no watcher reported, but needs no job on the compiler worker, and no lexing or parsing.
         */
        private fun reportedDiagnostics(root: String): List<CompilationResult>? {
            val (graph, libraries, buffers) =
                synchronized(lifecycle) {
                    if (closed || discovery.get().problem != null || project.scope(root) == null) return null
                    Triple(project, dependencies, overlays.toMap())
                }
            return try {
                XdkProjectQueries(graph, buffers, libraries, compiler::compileTree, { false }, diagnosticCache = diagnosticCache)
                    .reported()
            } catch (_: IOException) {
                null
            } catch (_: UncheckedIOException) {
                null
            }
        }

        /**
         * Each of [symbols] and of their children, with the names of the declarations that it is in, after [containers],
         * outermost first. A module isn't one of them: what it holds is in it as its module ([SymbolInfo.within]).
         */
        private fun contained(
            symbols: List<SymbolInfo>,
            containers: List<String>,
        ): List<Pair<SymbolInfo, List<String>>> =
            symbols.flatMap {
                // nor is an anonymous class: its name is the compiler's, with a colon that no source can write
                val inside = if (it.kind == SymbolInfo.SymbolKind.MODULE || ':' in it.name) containers else containers + it.name
                listOf(it to containers) + contained(it.children, inside)
            }

        // ----- what the name resolved to -------------------------------------------------------------

        /**
         * Resolve within the current module snapshot. Compiled dependencies with no source location
         * cannot supply a navigable declaration.
         */
        override fun findDefinition(
            uri: String,
            line: Int,
            column: Int,
        ): Location? {
            if (module(uri) == null && hasProject(uri)) {
                return workspaceNavigation(uri)?.definition(uri, line, column)
            }
            val module = module(uri)
            val declaration =
                module?.document(uri)?.semantics?.definitionLocationAt(line, column)
                    // from the library's binary, which a library source's compile on its own cannot resolve names in
                    ?: return if (isLibraryDocument(uri)) binaryDefinitionAsync(uri, line, column).join() else null
            return module.sourceUri(declaration.sourceName)?.let {
                locationOf(it, declaration.range.toRange())
            }
        }

        private fun binaryDefinitionAsync(
            uri: String,
            line: Int,
            column: Int,
        ): CompletableFuture<Location?> =
            libraryQuery("library-definition", uri) { XdkLibrarySources.definition(uri, line, column) }
                .mapCancellable { it?.let { found -> locationOf(found.sourceName ?: uri, found.range.toRange()) } }

        override fun findDeclaration(
            uri: String,
            line: Int,
            column: Int,
        ): Location? = findDeclarations(uri, line, column).singleOrNull()

        override fun findDeclarations(
            uri: String,
            line: Int,
            column: Int,
        ): List<Location> {
            if (module(uri) == null && hasProject(uri)) {
                return workspaceNavigation(uri)?.declarations(uri, line, column).orEmpty()
            }
            val module = module(uri) ?: return emptyList()
            return module.locations(
                module
                    .document(uri)
                    ?.semantics
                    ?.declarationLocationsAt(line, column)
                    .orEmpty(),
            )
        }

        override fun findReferences(
            uri: String,
            line: Int,
            column: Int,
            includeDeclaration: Boolean,
        ): List<Location> = findReferencesAsync(uri, line, column, includeDeclaration).join()

        override fun findReferencesAsync(
            uri: String,
            line: Int,
            column: Int,
            includeDeclaration: Boolean,
        ): CompletableFuture<List<Location>> =
            if (synchronized(lifecycle) { project.scope(uri) != null }) {
                projectQuery(
                    ProjectQueryKey(uri, ProjectQueryKind.REFERENCES),
                    emptyList(),
                    asks = listOf(line, column, includeDeclaration),
                ) {
                    it.references(uri, line, column, includeDeclaration)
                }
            } else {
                // the uses in the document's own module, if it is compiled, then, of a library's, the workspace's
                val own = moduleReferences(uri, line, column, includeDeclaration)
                ofLibraryAsync(uri, line, column, XdkWorkspaceNavigation::libraryReferences).mapCancellable { own + it }
            }

        private fun moduleReferences(
            uri: String,
            line: Int,
            column: Int,
            includeDeclaration: Boolean,
        ): List<Location> {
            val module = module(uri) ?: return emptyList()
            val symbol = module.document(uri)?.semantics?.referencedAt(line, column) ?: return emptyList()
            return module.documents
                .flatMap { (sourceUri, document) ->
                    document.semantics
                        ?.let { it.occurrences + it.importNames }
                        .orEmpty()
                        .filter {
                            it.symbol == symbol &&
                                (includeDeclaration || it.role != SemanticModel.Role.DECLARATION)
                        }.map { locationOf(sourceUri, it.range.toRange()) }
                }.distinct()
                .sortedWith(compareBy(Location::uri, Location::startLine, Location::startColumn))
        }

        override fun prepareRename(
            uri: String,
            line: Int,
            column: Int,
        ): PrepareRenameResult? =
            renameRange(uri, line, column)?.also {
                if (isProjectRename(uri, line, column)) prepareProjectRename(uri, line, column)
            }

        /**
         * Starts the compile that a project rename's proof starts from, the revision's, which code actions share
         * ([XdkProjectQueries.prepareRename]), unless one is under way: the rename comes once its new name is typed, and
         * then finds it, or waits for the rest of it on the compiler worker. An edit meanwhile retires it, as it retires
         * every project query, and the rename compiles that revision's itself.
         */
        private fun prepareProjectRename(
            uri: String,
            line: Int,
            column: Int,
        ) {
            synchronized(lifecycle) {
                if (projectQueries.keys.none { it.kind == ProjectQueryKind.PREPARE_RENAME }) {
                    projectQuery(
                        ProjectQueryKey(uri, ProjectQueryKind.PREPARE_RENAME),
                        Unit,
                        graph = { renameGraph(uri, line, column) },
                    ) { it.prepareRename() }
                }
            }
        }

        /**
         * The graph that a project rename at the position proves over: its declaration's module's [XdkProject.reach], as
         * no other module can use the member, so a module that does not compile elsewhere in the workspace neither refuses
         * the rename nor makes it compile there (#926). The whole graph for an import, a package or a module, whose new
         * name any module may already hold.
         */
        private fun renameGraph(
            uri: String,
            line: Int,
            column: Int,
        ): XdkProject =
            synchronized(lifecycle) {
                val model = module(uri)?.document(uri)?.semantics
                val symbol = model?.takeIf { it.importAt(line, column) == null }?.symbolAt(line, column)
                val declaration =
                    symbol
                        ?.takeIf { it.kind != SemanticModel.SymbolKind.PACKAGE && it.kind != SemanticModel.SymbolKind.MODULE }
                        ?.let {
                            it.declarationSource ?: model.parameters[it.id]
                                ?.method
                                ?.let(model::symbol)
                                ?.declarationSource
                        }
                declaration?.let { project.scope(it) }?.let { project.reach(it) } ?: project
            }

        /** The range that a rename at the position renames, and the name there, or null where nothing is renamed. */
        private fun renameRange(
            uri: String,
            line: Int,
            column: Int,
        ): PrepareRenameResult? {
            val model = module(uri)?.takeIf { it.succeeded }?.document(uri)?.semantics ?: return null
            if (hasProject(uri)) {
                model.importAt(line, column)?.let { alias ->
                    val position = SemanticModel.Position(line, column)
                    val range = (alias.uses + alias.declaration).single { position in it }
                    return PrepareRenameResult(range.toRange(), alias.name)
                }
            }
            val symbol =
                model.symbolAt(line, column)?.takeIf {
                    it.renameable || isProjectTarget(uri, model, it)
                } ?: return null
            if (
                symbol.kind == SemanticModel.SymbolKind.MODULE &&
                model.occurrenceAt(line, column)?.name != symbol.name
            ) {
                return null
            }
            val range =
                model.occurrences
                    .firstOrNull {
                        it.symbol == symbol.id &&
                            it.name != "super" &&
                            SemanticModel.Position(line, column) in it.range
                    }?.range ?: return null
            return PrepareRenameResult(range.toRange(), symbol.name)
        }

        /**
         * Eligibility is provisional; the worker proves binding/dispatch preservation before editing.
         */
        private fun isProjectTarget(
            uri: String,
            model: SemanticModel,
            symbol: SemanticModel.Symbol,
        ): Boolean =
            (
                symbol.kind == SemanticModel.SymbolKind.PACKAGE &&
                    symbol.declarationSource == null &&
                    symbol.dependency == null &&
                    hasProject(uri)
            ) ||
                (
                    symbol.name != "construct" &&
                        (
                            symbol.kind != SemanticModel.SymbolKind.PARAMETER ||
                                symbol.id in model.parameters
                        ) &&
                        symbol.kind in
                        setOf(
                            SemanticModel.SymbolKind.METHOD,
                            SemanticModel.SymbolKind.TYPE,
                            SemanticModel.SymbolKind.PROPERTY,
                            SemanticModel.SymbolKind.PACKAGE,
                            SemanticModel.SymbolKind.MODULE,
                            SemanticModel.SymbolKind.PARAMETER,
                        ) &&
                        (
                            symbol.declarationSource
                                ?: model.parameters[symbol.id]
                                    ?.method
                                    ?.let(model::symbol)
                                    ?.declarationSource
                        )?.let {
                            synchronized(lifecycle) {
                                project.scope(uri) != null && project.scope(it) != null
                            }
                        } == true
                )

        /**
         * Hosts that own persistent source settings can accept the graph replacement with the edit. As [renameAsync], a
         * rename that can't be proven now fails with an unproven [RenameRefused], and one whose project changed while it
         * was proven with [RenameOvertaken]; a cancellation of the returned future reaches the proof.
         */
        fun renameProposalAsync(
            uri: String,
            line: Int,
            column: Int,
            newName: String,
        ): CompletableFuture<XdkRenameProposal?> =
            if (isProjectRename(uri, line, column)) {
                projectQuery(
                    ProjectQueryKey(uri, ProjectQueryKind.RENAME_PROPOSAL),
                    null,
                    ::projectRenameRefusal,
                    asks = listOf(line, column, newName),
                    graph = { renameGraph(uri, line, column) },
                ) {
                    it.renameProposal(uri, line, column, newName)
                }
            } else {
                renameAsync(uri, line, column, newName).mapCancellable { it?.let(::XdkRenameProposal) }
            }

        /**
         * [renameAsync]'s proposal, which textDocument/rename answers with, and which also names what modules outside the
         * workspace may use; as there, a rename that changes the configured source modules is refused.
         */
        fun plainRenameAsync(
            uri: String,
            line: Int,
            column: Int,
            newName: String,
        ): CompletableFuture<XdkRenameProposal?> =
            if (isProjectRename(uri, line, column)) {
                projectQuery(
                    ProjectQueryKey(uri, ProjectQueryKind.RENAME),
                    null,
                    ::projectRenameRefusal,
                    asks = listOf("plainRename", line, column, newName),
                    graph = { renameGraph(uri, line, column) },
                ) {
                    it.plainRename(uri, line, column, newName)
                }
            } else {
                renameAsync(uri, line, column, newName).mapCancellable { it?.let(::XdkRenameProposal) }
            }

        /** Preserve automatic resource roots when replacing only the graph's binary inputs. */
        internal fun sourceModuleInputs(): List<XdkSourceModule> = synchronized(lifecycle) { project.buildOrder() }

        /** Detached effective inputs for host settings views; never compiler-owned objects. */
        internal fun effectiveSourceModules(): List<XdkSourceModule> =
            synchronized(lifecycle) {
                project.buildOrder().map { module ->
                    XdkSourceModule(
                        module.name,
                        module.uri,
                        module.dependencies,
                        XdkResources.roots(module.root, module.resourceFiles).map {
                            it.toURI().toString()
                        },
                    )
                }
            }

        /** Modules under [roots] that consume the current graph, for the host to add; nothing is installed. */
        internal fun discoverConsumers(roots: List<File>): XdkConsumerDiscovery.Result {
            val (buffers, graph) = synchronized(lifecycle) { overlays.toMap() to project.modules.values.toList() }
            return XdkConsumerDiscovery.discover(roots, graph, buffers, replacesLibraries()) {
                synchronized(lifecycle) { closed }
            }
        }

        /**
         * Compiler-proven edits for IDE file-tree operations; no filesystem or configuration writes.
         */
        fun renameFilesAsync(files: Map<String, String>): CompletableFuture<WorkspaceEdit?> =
            plainRenameFilesAsync(files).mapCancellable { it?.edit }

        /**
         * workspace/willRenameFiles' proposal: the edit without the requested moves, which the client makes itself, and
         * what the moves change that modules outside the workspace may use; none for moves that change the configured
         * source modules, which the request can't carry.
         */
        fun plainRenameFilesAsync(files: Map<String, String>): CompletableFuture<XdkRenameProposal?> =
            renameFilesProposalAsync(files).mapCancellable { proposal ->
                proposal?.takeIf { it.sourceModules == null }?.let {
                    val originals = files.keys.mapNotNull(XdkSources::file).toSet()
                    XdkRenameProposal(
                        it.edit.copy(renames = it.edit.renames.filterKeys { from -> XdkSources.file(from) !in originals }),
                        outsideUses = it.outsideUses,
                    )
                }
            }

        /** Full file-move transaction with an optional host-owned source graph replacement. */
        fun renameFilesProposalAsync(files: Map<String, String>): CompletableFuture<XdkRenameProposal?> {
            // Refuse links before canonicalization loses the requested file identity or captures a
            // source snapshot for an alias. The compiler proof below performs the remaining checks.
            if (
                files.keys.any { uri ->
                    runCatching { Files.isSymbolicLink(Path.of(URI(uri))) }.getOrDefault(true)
                }
            ) {
                return CompletableFuture.completedFuture(null)
            }
            val scope =
                synchronized(lifecycle) {
                    files.keys.firstNotNullOfOrNull { uri ->
                        project.scope(uri)
                            ?: XdkSources.file(uri)?.toPath()?.let { path ->
                                project.modules.values
                                    .firstOrNull { it.root.toPath().startsWith(path) }
                                    ?.uri
                            }
                    }
                } ?: return CompletableFuture.completedFuture(null)
            return projectQuery(ProjectQueryKey(scope, ProjectQueryKind.FILE_RENAME), null, asks = files) {
                it.renameFilesProposal(files)
            }
        }

        override fun getCodeActions(
            uri: String,
            range: Range,
            diagnostics: List<Diagnostic>,
        ): List<CodeAction> = getCodeActionsAsync(uri, range, diagnostics).join()

        /**
         * Starts the graph's compile that code actions prove against, as a background query, which yields to the editor's
         * work. The requests that come while it is pending share it; a change of the graph retires it, as it does a
         * request's.
         */
        private fun prepareCodeActions() {
            val root = synchronized(lifecycle) { project.buildOrder().firstOrNull()?.uri } ?: return
            projectQuery(ProjectQueryKey(root, ProjectQueryKind.CODE_ACTION_BASE), Unit, asks = Unit) { it.prepareCodeActions() }
        }

        /** Each kind's proofs run only when it is asked for: a request for one kind proves no other. */
        override fun getCodeActionsAsync(
            uri: String,
            range: Range,
            diagnostics: List<Diagnostic>,
            kinds: Set<CodeAction.CodeActionKind>,
        ): CompletableFuture<List<CodeAction>> = getCodeActionsAsync(uri, range, diagnostics, kinds) {}

        /**
         * As [getCodeActionsAsync]; [compiled] gets the module compiles that the request ran, which the server logs. A
         * request that the editor sent as the caret moved ([CodeActionTrigger.AUTOMATIC]) and that names no diagnostics
         * waits for no compile while no revision has one to prove against: it is answered ContentModified, and the
         * graph's compile starts in the background ([prepareCodeActions]) for the requests after it. LSP4IJ sends such
         * a request again at its next check of the intentions (since 0.31.1, redhat-developer/lsp4ij#2826), which the
         * compile's diagnostics make, and VS Code's client takes it as no actions, which it asks for again as the
         * diagnostics change. An empty answer, which LSP4IJ kept until the caret moved, would hide the actions at the
         * caret until then. A quick fix, which names its diagnostics, still waits, as does a request of a client that
         * names no [trigger]. A request that the user asked for ([CodeActionTrigger.INVOKED]) is the editor's work: the
         * background queries yield to it, as to a rename.
         */
        fun getCodeActionsAsync(
            uri: String,
            range: Range,
            diagnostics: List<Diagnostic>,
            kinds: Set<CodeAction.CodeActionKind>,
            trigger: CodeActionTrigger? = null,
            compiled: (CodeActionCompiles) -> Unit,
        ): CompletableFuture<List<CodeAction>> =
            if (kinds.isEmpty()) {
                CompletableFuture.completedFuture(emptyList())
            } else if (trigger == CodeActionTrigger.AUTOMATIC && diagnostics.isEmpty() && hasProject(uri) && actionCache.base() == null) {
                prepareCodeActions()
                compiled(CodeActionCompiles(0, 0, cachedBase = false, building = true))
                CompletableFuture.failedFuture(
                    ResponseErrorException(
                        ResponseError(
                            ResponseErrorCode.ContentModified,
                            "The compile that code actions prove against is being made",
                            null,
                        ),
                    ),
                )
            } else if (hasProject(uri)) {
                // a request that shares another's answer compiles nothing of its own, which its report says
                val kind =
                    if (trigger ==
                        CodeActionTrigger.INVOKED
                    ) {
                        ProjectQueryKind.INVOKED_CODE_ACTIONS
                    } else {
                        ProjectQueryKind.CODE_ACTIONS
                    }
                projectQuery(ProjectQueryKey(uri, kind, range, kinds = kinds), emptyList(), asks = diagnostics) {
                    it.codeActions(uri, range, diagnostics, kinds, compiled)
                }
            } else {
                CompletableFuture.completedFuture(
                    if (isLibraryDocument(uri) || CodeAction.CodeActionKind.SOURCE !in kinds) {
                        emptyList()
                    } else {
                        analysis(uri)
                            ?.let { analysis ->
                                val model = analysis.semantics
                                val text = currentText(uri)
                                if (model == null || text == null) emptyList() else XdkDocumentation.actions(uri, text, range, model)
                            }.orEmpty()
                    },
                )
            }

        override fun rename(
            uri: String,
            line: Int,
            column: Int,
            newName: String,
        ): WorkspaceEdit? = renameAsync(uri, line, column, newName).join()

        /**
         * The edit of the rename, or null when its proof refuses it. A rename that can't be proven now fails with an
         * unproven [RenameRefused] that says why: discovery has a problem, or the document's module has not compiled, or
         * did not. One whose sources changed while it was proven fails with [RenameOvertaken].
         */
        override fun renameAsync(
            uri: String,
            line: Int,
            column: Int,
            newName: String,
        ): CompletableFuture<WorkspaceEdit?> {
            if (isProjectRename(uri, line, column)) {
                return projectQuery<WorkspaceEdit?>(
                    ProjectQueryKey(uri, ProjectQueryKind.RENAME),
                    null,
                    ::projectRenameRefusal,
                    asks = listOf("rename", line, column, newName),
                    graph = { renameGraph(uri, line, column) },
                ) {
                    it.rename(uri, line, column, newName)
                }
            }
            val (request, previous) =
                synchronized(lifecycle) {
                    if (closed) return closedAdapter()

                    fun unproven(reason: String) = CompletableFuture.failedFuture<WorkspaceEdit?>(RenameRefused(reason, unproven = true))
                    discovery.get().problem?.let { return unproven(discoveryRename(it)) }
                    val compilation = currentCompilation(uri) ?: return unproven(notYetCompiledRename(moduleName(analysisScope(uri))))
                    val module = completed[compilation.scope] ?: return unproven(notYetCompiledRename(moduleName(compilation.scope)))
                    if (!module.succeeded) return unproven(uncompiledRename(listOf(moduleName(compilation.scope))))
                    if (renameRange(uri, line, column) == null) {
                        return CompletableFuture.completedFuture(null)
                    }
                    val request =
                        RenameRequest(
                            compilation,
                            module,
                            uri,
                            Position(line, column),
                            newName,
                            queueTrace,
                            ::runRename,
                        )
                    request to replacePending(renames, uri, request)
                }
            previous?.result?.cancel(false)
            return request.result
        }

        /**
         * Why the graph can't prove a project rename ([projectQuery]): discovery's [problem], or, without one, a change
         * of the graph that took the document out of it since the rename found it in it.
         */
        private fun projectRenameRefusal(problem: String?): Throwable =
            problem?.let { RenameRefused(discoveryRename(it), unproven = true) } ?: RenameOvertaken()

        /**
         * The module whose root is [scope], as a client is told of it: by its name in the graph, or by its root's file.
         * Call while holding [lifecycle].
         */
        private fun moduleName(scope: String): String =
            project.modules.values
                .firstOrNull { it.uri == scope }
                ?.name ?: XdkSources.file(scope)?.name ?: scope

        private fun isProjectRename(
            uri: String,
            line: Int,
            column: Int,
        ): Boolean =
            synchronized(lifecycle) {
                module(uri)?.document(uri)?.semantics?.let { model ->
                    model.importAt(line, column) != null ||
                        model.symbolAt(line, column)?.let { isProjectTarget(uri, model, it) } == true
                } == true && project.scope(uri) != null
            }

        private fun isStale(request: RenameRequest): Boolean =
            renames[request.uri] !== request ||
                request.result.isCancelled ||
                isOvertaken(request.compilation)

        /** Both proof attempts stay on the compiler worker and never replace the live analysis. */
        private fun runRename(request: RenameRequest) {
            try {
                val edit = proveRename(request)
                synchronized(lifecycle) {
                    if (isStale(request)) throw CancellationException()
                }
                request.result.complete(edit)
            } catch (_: CancellationException) {
                request.result.cancel(false)
            } catch (e: Exception) {
                request.result.completeExceptionally(e)
            } catch (e: Error) {
                request.result.completeExceptionally(e)
                throw e
            } finally {
                renames.remove(request.uri, request)
            }
        }

        private fun proveRename(request: RenameRequest): WorkspaceEdit? {
            val module = request.module

            fun compile(texts: Map<String, String>): CompilerRenameFacts? {
                if (isStale(request)) throw CancellationException()
                val heard = ErrorList()
                val errors = ErrorListener.cancellable(heard) { isStale(request) }
                val dependencies = module.inputs.open()
                val repository = dependencies.repository
                val sources =
                    module.sourceInputs?.let {
                        XdkSources.replay(
                            requireNotNull(XdkSources.file(request.compilation.scope)),
                            it,
                            texts,
                        )
                    }
                val compilation =
                    if (sources == null) {
                        compiler.compileSource(
                            Source(texts.getValue(request.compilation.uri), request.compilation.uri),
                            repository,
                            errors,
                        )
                    } else {
                        compiler.compileTree(sources, repository, errors)
                    }
                if (isStale(request)) throw CancellationException()
                return if (compilation.succeeded() && !heard.hasSeriousErrors()) {
                    compilation.renameFacts(dependencies)
                } else {
                    null
                }
            }

            fun proven(): WorkspaceEdit? {
                val source = module.document(request.uri)?.semantics?.sourceName ?: return null
                val before = compile(module.sourceTexts) ?: return null
                val plan =
                    XdkRename.plan(
                        before,
                        module.sourceTexts,
                        source,
                        request.position.line,
                        request.position.column,
                        request.name,
                    ) ?: return null
                val after = compile(plan.proposed) ?: return null
                if (!XdkRename.preservesBindings(before, after, plan)) return null
                return plan.workspaceEdit { name -> module.sourceUri(name) ?: return null }
            }
            val edit = proven()
            // A closed file can change without a watcher event. An answer of that old snapshot, an edit or a refusal, is
            // overtaken.
            if (module.sourceInputs != null) {
                val current =
                    try {
                        captureSources(request.compilation) { isStale(request) }?.inputs
                    } catch (_: IOException) {
                        return null
                    }
                if (current != module.sourceInputs) throw RenameOvertaken()
            }
            return edit
        }

        /** Whether [uri] is a source of a module of the graph, which the graph's queries read. */
        internal fun hasProject(uri: String): Boolean = synchronized(lifecycle) { project.scope(uri) != null }

        /**
         * Whether [uri], a source of a module of the graph, opening with [content], leaves each analysis that read its file
         * reading what it read: each module that holds it, or may use it as a resource, finished, running or as a build
         * that its consumers' analyses compiled, read [content] of it, or has not read it yet. False when one read other
         * text, as of a file that changed on disk since, which no watcher has reported yet.
         */
        internal fun opensUnchanged(
            uri: String,
            content: String,
        ): Boolean =
            synchronized(lifecycle) {
                val file = XdkSources.file(uri) ?: return false
                val scopes = inputScopes(uri)
                val overlay = mapOf(file to content)
                project.scope(uri) != null &&
                    scopes.all { scope ->
                        val root =
                            project.modules.values
                                .firstOrNull { it.uri == scope }
                                ?.root ?: XdkSources.file(scope)
                        val running = requests[scope]?.takeUnless { it.result.isDone }
                        when {
                            root == null -> false

                            running != null -> readsUnchanged(running, file, root, overlay)

                            // what no analysis has read, as of a module that none compiled, it reads as it opens
                            else -> sourceInputs(scope)?.let { XdkFileChanges.unchanged(file, root, it, overlay) } ?: true
                        }
                    }
            }

        /**
         * What the workspace's modules have of the declaration that the name at this position of the library document [uri]
         * names, as [find] gives it for the place where the library's source declares it; none for any other document. The
         * library is no module of the graph, so the graph is asked as a whole.
         */
        private fun <T> ofLibrary(
            uri: String,
            line: Int,
            column: Int,
            find: XdkWorkspaceNavigation.(Location) -> List<T>,
        ): List<T> = ofLibraryAsync(uri, line, column, find).join()

        private fun <T> ofLibraryAsync(
            uri: String,
            line: Int,
            column: Int,
            find: XdkWorkspaceNavigation.(Location) -> List<T>,
        ): CompletableFuture<List<T>> {
            val root =
                uri.takeIf(::isLibraryDocument)?.let { synchronized(lifecycle) { project.buildOrder().firstOrNull()?.uri } }
                    ?: return CompletableFuture.completedFuture(emptyList())
            val module = module(uri)
            val semantics = module?.document(uri)?.semantics
            val symbol = semantics?.referencedAt(line, column)?.let(semantics::symbol)
            // no other module can name a local variable
            if (symbol?.kind == SemanticModel.SymbolKind.VARIABLE) return CompletableFuture.completedFuture(emptyList())
            val declared =
                symbol?.declaration?.let { range -> module.sourceUri(symbol.declarationSource)?.let { locationOf(it, range.toRange()) } }
            // the server starts a query under its document lock, so what the compiler's worker answers is not waited for here
            val declaration =
                if (declared != null || isUncompiledLibraryDocument(uri)) {
                    CompletableFuture.completedFuture(declared)
                } else {
                    binaryDefinitionAsync(uri, line, column)
                }
            return declaration.composeCancellable { found ->
                // an attached source is not compiled: there only a declaration's own name answers, not one that refers to it
                val at = found ?: Location(uri, line, column, line, column)
                navigationAsync(root).mapCancellable { it?.find(at.copy(uri = librarySource(at.uri))).orEmpty() }
            }
        }

        /**
         * The URI of the file whose text the library document [uri] is, by which the compiler's answers name it: an editor
         * may show it as ecstasy-library content. Any other [uri] is its own.
         */
        private fun librarySource(uri: String): String =
            synchronized(lifecycle) { dependencies.modules.values.firstNotNullOfOrNull { it.snapshot(uri) } }
                ?: XdkLibrarySources
                    .fileOf(uri)
                    ?.takeIf { XdkLibrarySources.isCopy(uri) }
                    ?.toURI()
                    ?.toString()
                ?: uri

        private fun workspaceNavigation(uri: String): XdkWorkspaceNavigation? = navigationAsync(uri).join()

        private fun navigationAsync(uri: String): CompletableFuture<XdkWorkspaceNavigation?> =
            projectQuery(
                ProjectQueryKey(uri, ProjectQueryKind.NAVIGATION),
                null,
                asks = Unit,
            ) {
                it.navigation()
            }

        override fun prepareTypeHierarchy(
            uri: String,
            line: Int,
            column: Int,
        ): List<TypeHierarchyItem> =
            if (hasProject(uri)) {
                workspaceNavigation(uri)?.prepareTypes(uri, line, column).orEmpty()
            } else {
                module(uri)
                    ?.types(uri, line, column)
                    .orEmpty()
                    .ifEmpty { ofLibrary(uri, line, column, XdkWorkspaceNavigation::libraryTypes) }
            }

        override fun findTypeDefinition(
            uri: String,
            line: Int,
            column: Int,
        ): Location? = findTypeDefinitions(uri, line, column).firstOrNull()

        override fun findTypeDefinitions(
            uri: String,
            line: Int,
            column: Int,
        ): List<Location> {
            if (module(uri) == null && hasProject(uri)) {
                return workspaceNavigation(uri)?.typeDefinitions(uri, line, column).orEmpty()
            }
            val module = module(uri) ?: return emptyList()
            return module.locations(
                module
                    .document(uri)
                    ?.semantics
                    ?.typeDefinitionLocationsAt(line, column)
                    .orEmpty(),
            )
        }

        override fun findImplementation(
            uri: String,
            line: Int,
            column: Int,
        ): List<Location> {
            if (hasProject(uri)) {
                return workspaceNavigation(uri)?.implementations(uri, line, column).orEmpty()
            }
            val module = module(uri)
            val own =
                module
                    ?.document(uri)
                    ?.semantics
                    ?.implementationLocationsAt(line, column)
                    .orEmpty()
            return module?.locations(own).orEmpty() + ofLibrary(uri, line, column, XdkWorkspaceNavigation::libraryImplementations)
        }

        private fun ModuleAnalysis.locations(locations: List<SemanticModel.SourceLocation>): List<Location> =
            locations
                .mapNotNull { target ->
                    sourceUri(target.sourceName)?.let { locationOf(it, target.range.toRange()) }
                }.distinct()
                .sortedWith(compareBy(Location::uri, Location::startLine, Location::startColumn))

        override fun getSupertypes(item: TypeHierarchyItem): List<TypeHierarchyItem> =
            if (hasProject(item.uri)) {
                workspaceNavigation(item.uri)?.parents(item).orEmpty()
            } else {
                module(item.uri)?.let { it.hierarchy.supertypes(it.own(item)) }.orEmpty()
            }

        override fun getSubtypes(item: TypeHierarchyItem): List<TypeHierarchyItem> =
            if (hasProject(item.uri)) {
                workspaceNavigation(item.uri)?.children(item).orEmpty()
            } else {
                val name = item.selectionRange.start
                module(item.uri)?.let { it.hierarchy.subtypes(it.own(item)) }.orEmpty() +
                    ofLibrary(item.uri, name.line, name.column, XdkWorkspaceNavigation::librarySubtypes)
            }

        override fun prepareCallHierarchy(
            uri: String,
            line: Int,
            column: Int,
        ): List<CallHierarchyItem> =
            if (hasProject(uri)) {
                workspaceNavigation(uri)?.prepareCalls(uri, line, column).orEmpty()
            } else {
                module(uri)
                    ?.callables(uri, line, column)
                    .orEmpty()
                    .ifEmpty { ofLibrary(uri, line, column, XdkWorkspaceNavigation::libraryCallables) }
            }

        override fun getIncomingCalls(item: CallHierarchyItem): List<CallHierarchyIncomingCall> =
            if (hasProject(item.uri)) {
                workspaceNavigation(item.uri)?.incoming(item).orEmpty()
            } else {
                val name = item.selectionRange.start
                val module = module(item.uri)?.takeIf { it.own(item) in it.calls }
                if (module != null) {
                    module.calls.incoming(module.own(item)) +
                        ofLibrary(item.uri, name.line, name.column, XdkWorkspaceNavigation::libraryCallers)
                } else {
                    // no compile of the document has the callable, as of a library's source that no editor has open or whose
                    // compile has none there, so the item is the workspace's ([prepareCallHierarchy]); an item of an earlier
                    // analysis or graph has no calls
                    ofLibrary(item.uri, name.line, name.column) { libraryCallers(item, it) }
                }
            }

        override fun getOutgoingCalls(item: CallHierarchyItem): List<CallHierarchyOutgoingCall> =
            if (hasProject(item.uri)) {
                workspaceNavigation(item.uri)?.outgoing(item).orEmpty()
            } else {
                module(item.uri)?.let { it.calls.outgoing(it.own(item)) }.orEmpty()
            }

        private fun SemanticModel.Range.toRange(): Range = Range(Position(start.line, start.column), Position(end.line, end.column))

        private fun locationOf(
            uri: String,
            range: Range,
        ): Location = Location(uri, range.start.line, range.start.column, range.end.line, range.end.column)

        // ----- copied cursor facts -------------------------------------------------------------------

        override fun getCompletions(
            uri: String,
            line: Int,
            column: Int,
            triggerCharacter: String?,
        ): List<CompletionItem> = getCompletionsAsync(uri, line, column, triggerCharacter).join()

        override fun getCompletionsAsync(
            uri: String,
            line: Int,
            column: Int,
            triggerCharacter: String?,
        ): CompletableFuture<List<CompletionItem>> {
            val compilation = synchronized(lifecycle) { requests[analysisScope(uri)] }
            val text = compilation?.overlays?.get(uri)
            return analyzeAtAsync(CursorKey(uri, CursorKind.COMPLETION), Position(line, column))
                .composeCancellable { partial ->
                    val ordinary = partial?.let { XdkCursorQueries.completions(it, text) }.orEmpty()
                    val site = partial?.sites?.singleOrNull()
                    val prefix = site?.memberPrefix
                    if (compilation == null || isOvertaken(compilation)) {
                        CompletableFuture.completedFuture(emptyList())
                    } else if (text == null || site?.kind != PartialSemanticModel.Kind.NAME ||
                        prefix == null || prefix.text.length < 2 || !hasProject(uri)
                    ) {
                        CompletableFuture.completedFuture(ordinary)
                    } else {
                        projectQuery(ProjectQueryKey(uri, ProjectQueryKind.COMPLETION_IMPORTS), emptyList()) {
                            if (isOvertaken(compilation)) return@projectQuery emptyList()
                            val imports = it.importCompletions(uri, text, prefix, ordinary.map { item -> item.label }.toSet())
                            if (isOvertaken(compilation)) emptyList() else ordinary + imports
                        }
                    }
                }
        }

        override fun getInlineCompletionsAsync(
            uri: String,
            position: Position,
            context: InlineCompletionContext,
        ): CompletableFuture<List<TextEdit>> {
            val compilation =
                synchronized(lifecycle) { requests[analysisScope(uri)] }
                    ?: return CompletableFuture.completedFuture(emptyList())
            val text = compilation.overlays[uri] ?: return CompletableFuture.completedFuture(emptyList())
            if (isLibraryDocument(uri) || !XdkInlineCompletions.eligible(text, position, context)) {
                return CompletableFuture.completedFuture(emptyList())
            }
            return analyzeAtAsync(CursorKey(uri, CursorKind.INLINE_COMPLETION), position)
                .mapCancellable { partial ->
                    if (partial == null || isOvertaken(compilation)) {
                        emptyList()
                    } else {
                        XdkInlineCompletions.project(text, position, context, XdkCursorQueries.completions(partial))
                    }
                }
        }

        override fun getSignatureHelp(
            uri: String,
            line: Int,
            column: Int,
        ): SignatureHelp? = getSignatureHelpAsync(uri, line, column).join()

        override fun getSignatureHelpAsync(
            uri: String,
            line: Int,
            column: Int,
        ): CompletableFuture<SignatureHelp?> {
            if (line < 0 || column < 0) return CompletableFuture.completedFuture(null)
            val position = SemanticModel.Position(line, column)
            analysis(uri)?.semantics?.let { model ->
                XdkCursorQueries.signatureHelp(model, position)?.let {
                    return CompletableFuture.completedFuture(it)
                }
            }
            return analyzeAtAsync(CursorKey(uri, CursorKind.SIGNATURE), Position(line, column))
                .mapCancellable { it?.let { model -> XdkCursorQueries.signatureHelp(model, position) } }
        }

        private val queueTrace = CompilerQueueTrace()
        private val lifecycle = Any()
        private var closed = false

        /** Under lifecycle: how many times a change retired analyses or the queries on them ([retirements]). */
        private var retirements = 0L

        /** Under lifecycle: the compile of each module that a release kept for its closed members' queries ([releaseClosed]). */
        private val kept = mutableMapOf<String, Request>()

        /** Under lifecycle: the XDK copy's compile that the worker runs now, if one does; see [yieldCopyCompiles]. */
        private var runningCopy: Request? = null

        /** Under lifecycle: the project query that the worker runs now, if one does; see [yieldBackground]. */
        private var runningProject: ProjectRequest<*>? = null

        /** Under lifecycle: whether [compilesLibraries] has logged that the heap is too small for a library's compile. */
        private var smallHeapLogged = false

        /** Replaced only under lifecycle; each request captures its immutable dependency set. */
        private var dependencies = XdkDependencies(emptyList())
        private var project = XdkProject(emptyList())
        private val builds = ConcurrentHashMap<String, CachedBuild>()
        private val scheduled = mutableMapOf<Request, Future<*>>()
        private val debouncer =
            ScheduledThreadPoolExecutor(1) { work ->
                Thread(work, "xtc-debounce").apply { isDaemon = true }
            }.apply { removeOnCancelPolicy = true }
        private val schedule: (Runnable) -> Future<*> =
            debounce ?: { work -> debouncer.schedule(work, DEBOUNCE_MILLIS, TimeUnit.MILLISECONDS) }

        /**
         * Only current, completed module analyses belong here; a member edit drops all previous views.
         */
        private val completed = ConcurrentHashMap<String, ModuleAnalysis>()

        private val overlays = linkedMapOf<String, String>()
        private val scopes = mutableMapOf<String, String>()
        private val requests = ConcurrentHashMap<String, Request>()
        private val cursors = ConcurrentHashMap<CursorKey, CursorRequest>()
        private val renames = ConcurrentHashMap<String, RenameRequest>()
        private val projectQueries = ConcurrentHashMap<ProjectQueryKey, ProjectRequest<*>>()
        private val libraryQueries = ConcurrentHashMap<CompletableFuture<*>, CompilerQueueTrace.Work>()
        private val diagnosticCache = XdkDiagnosticIndex()
        private val navigationIndex = XdkNavigationIndex()
        private val actionCache = XdkCodeActionCache()

        /**
         * Under lifecycle: the sources that [unwatchedChanges] last found changed, of each open module outside the graph,
         * which it checks again once the module's analysis has read others.
         */
        private val unwatchedFound = mutableMapOf<String, XdkSources.Inputs>()

        /** Under lifecycle: how many times [unwatchedChanges] had modules to check, which turns the module it starts at. */
        private var unwatchedTurns = 0L

        /** The latest revision's compile for code actions, if one was compiled; tests compare its modules' outcomes. */
        internal fun codeActionBase(): XdkCodeActionCache.Base? = actionCache.base()

        /**
         * A ThreadPoolExecutor rather than Executors.newSingleThreadExecutor, because the latter wraps
         * the queue where nothing can see it, and how many documents are waiting is the number that
         * says whether one-at-a-time has become a problem.
         */
        private val compiles =
            ThreadPoolExecutor(
                1,
                1,
                0L,
                TimeUnit.MILLISECONDS,
                LinkedBlockingQueue(),
            ) { r -> Thread(r, "xtc-compile").apply { isDaemon = true } }

        private companion object {
            const val SHUTDOWN_SECONDS = 5L

            /** Enough to keep parsing past ordinary mistakes; structural views do not report them. */
            const val MAX_STRUCTURE_ERRORS = 100
            const val DEBOUNCE_MILLIS = 100L

            /** A file event's update is read again when a background walk installs first; it rarely needs a second try. */
            const val MAX_EVENT_ATTEMPTS = 3

            /** A build compiles again when its files change on disk as it compiles; only a file that keeps changing needs a third. */
            const val MAX_BUILD_ATTEMPTS = 3

            /** Translate a UTF-16 editor position without consuming or modifying the compiler input. */
            fun cursorPosition(
                source: Source,
                position: Position,
                errors: ErrorListener,
            ): Long? {
                if (position.line < 0 || position.column < 0) return null
                val cursor = source.copy()
                while (
                    cursor.hasNext() &&
                    (
                        cursor.line < position.line ||
                            (cursor.line == position.line && cursor.offset < position.column)
                    )
                ) {
                    if (errors.isAbortDesired) throw CancellationException()
                    cursor.next()
                }
                return cursor.position.takeIf {
                    cursor.line == position.line && cursor.offset == position.column
                }
            }

            fun analyzeIncomplete(
                source: Source,
                sources: ModuleInfo?,
                cursor: Long,
                repository: ModuleRepository?,
                errors: ErrorListener,
            ): EmbeddingSupport.PartialAnalysis {
                val support = XdkLibraries.support
                return if (sources == null) {
                    support.analyzeIncomplete(source, cursor, repository, errors)
                } else {
                    support.analyzeIncomplete(
                        sources,
                        checkNotNull(XdkSources.file(source.fileName)),
                        cursor,
                        repository,
                        errors,
                    )
                }
            }
        }
    }
