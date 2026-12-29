package org.xvm.lsp.adapter.xdk

import org.slf4j.LoggerFactory
import org.xvm.api.EmbeddingSupport
import org.xvm.asm.Constants.ECSTASY_MODULE
import org.xvm.asm.ErrorList
import org.xvm.asm.ErrorListener
import org.xvm.asm.ModuleRepository
import org.xvm.compiler.Source
import org.xvm.lsp.adapter.CodeAction
import org.xvm.lsp.adapter.CodeAction.CodeActionKind
import org.xvm.lsp.adapter.CodeActionCompiles
import org.xvm.lsp.adapter.CompletionItem
import org.xvm.lsp.adapter.Range
import org.xvm.lsp.adapter.RenameOvertaken
import org.xvm.lsp.adapter.RenameRefused
import org.xvm.lsp.adapter.WorkspaceEdit
import org.xvm.lsp.model.CompilationResult
import org.xvm.lsp.model.Diagnostic
import org.xvm.lsp.model.Location
import org.xvm.lsp.model.SymbolInfo
import org.xvm.lsp.util.ExecutionTrace
import org.xvm.lsp.util.inSeconds
import org.xvm.tool.ModuleInfo
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * Worker-only whole-graph queries. Capture every configured module before compiling any of them.
 * Proof compilations never update the live diagnostics, source build cache or editor buffers. Only
 * detached locations/edits leave this object; compiler identities die with each query.
 */
internal class XdkProjectQueries(
    private val project: XdkProject,
    private val overlays: Map<String, String>,
    private val dependencies: XdkDependencies,
    private val compiler: (ModuleInfo, ModuleRepository?, ErrorListener) -> EmbeddingSupport.Compilation,
    private val cancelled: () -> Boolean,
    private val discoverImports: Boolean = false,
    private val diagnosticCache: XdkDiagnosticIndex = XdkDiagnosticIndex(),
    private val navigationIndex: XdkNavigationIndex = XdkNavigationIndex(),
    private val actionCache: XdkCodeActionCache = XdkCodeActionCache(),
    // The folders discovery walks; a root moved outside them would leave the discovered graph.
    private val discoveryFolders: List<File> = emptyList(),
    // What discovery leaves out of them; a root moved there would leave the discovered graph too.
    private val discoveryExclusions: XdkWorkspaceDiscovery.Exclusions = XdkWorkspaceDiscovery.Exclusions.NONE,
    // Whether the graph is a Gradle model's own, which holds every module of its composite build.
    private val composite: Boolean = false,
    // The editors' documents as they are when the query checks that its sources are current (isCurrent).
    private val liveOverlays: () -> Map<String, String> = { overlays },
    // Told the name of each module as its compile starts, and null as it ends, which the query's progress shows.
    private val compiling: (String?) -> Unit = {},
) {
    private val captured =
        project.buildOrder().associateWith { module ->
            try {
                Result.success(
                    XdkSources.capture(module.root, overlays, module.resourceFiles, cancelled),
                )
            } catch (failure: IOException) {
                Result.failure(failure)
            }
        }
    private val sources =
        captured.mapNotNull { (module, result) -> result.getOrNull()?.let { module to it } }.toMap()
    private val texts =
        sources.values.flatMap { it.inputs.text.entries }.associate { it.key.path to it.value }
    private val uris = sources.values.flatMap { it.sourceUris.entries }.associate { it.toPair() }

    private val compiled = AtomicInteger()

    /** How long this query's module compiles took, by module name, each module's compiles together. */
    private val compileDurations = ConcurrentHashMap<String, Duration>()

    /** The module compiles that this query ran so far, which the server's log reports. */
    val compiles: Int get() = compiled.get()

    private fun compileTree(
        input: ModuleInfo,
        repository: ModuleRepository?,
        errors: ErrorListener,
    ): EmbeddingSupport.Compilation {
        val start = TimeSource.Monotonic.markNow()
        val module = input.qualifiedModuleName ?: input.fileName
        compiling(module)
        return try {
            compiler(input, repository, errors).also {
                compiled.incrementAndGet()
                compileDurations.merge(module, start.elapsedNow(), Duration::plus)
            }
        } finally {
            compiling(null)
        }
    }

    /**
     * How long this query's module compiles took together, and the [count] modules that took longest, as in `12.4 s
     * (ecstasy.xtclang.org 11.1 s, json.xtclang.org 0.6 s)`, for its log line.
     */
    fun compileTimes(count: Int = 3): String {
        val times = compileDurations.toMap()
        val slowest =
            times.entries
                .sortedByDescending { it.value }
                .take(count)
                .joinToString { (module, time) -> "$module ${time.inSeconds()}" }
        return "${times.values.fold(Duration.ZERO, Duration::plus).inSeconds()} ($slowest)"
    }

    /**
     * The diagnostics last reported, when the graph's inputs are those they were made from, or null: a check that
     * reads the inputs, with no compile, lexing or parsing.
     */
    fun reported(): List<CompilationResult>? = diagnosticCache.snapshot().takeIf { it.revision == revision() }?.results

    /** Read-only graph compilation, with no live AST installation or artificial open buffers. */
    fun diagnostics(): List<CompilationResult> {
        val revision = revision()
        val previous = diagnosticCache.snapshot()
        // the navigation index as this run left it, which it publishes against
        var previousNavigation = navigationIndex.snapshot()
        val navigationBuilds = previousNavigation.builds.filterKeys { uri -> project.modules.values.any { it.uri == uri } }.toMutableMap()
        if (previous.revision == revision && isCurrent()) return previous.results
        val builds = linkedMapOf<String, XdkDiagnosticIndex.Build>()
        val artifacts = dependencies.modules.filterKeys { it !in project.modules }.toMutableMap()
        val results =
            project.buildOrder().map { module ->
                checkCurrent()
                val source = sources[module]
                val uri = source?.uri(module.root) ?: module.uri
                val missing =
                    module.dependencies.filter {
                        it !in artifacts && it !in XdkLibraries.moduleNames
                    }
                if (source == null || missing.isNotEmpty()) {
                    CompilationResult.withDiagnostics(
                        uri,
                        listOf(
                            Diagnostic(
                                location = Location(uri, 0, 0, 0, 0),
                                severity = Diagnostic.Severity.ERROR,
                                message =
                                    if (source == null) {
                                        "Cannot read source for ${module.name}"
                                    } else {
                                        "Dependencies unavailable: ${missing.joinToString()}"
                                    },
                                code =
                                    if (source == null) {
                                        Diagnostic.Codes.SOURCE_UNAVAILABLE
                                    } else {
                                        Diagnostic.Codes.DEPENDENCY_FAILED
                                    },
                                source = Diagnostic.SOURCE,
                            ),
                        ),
                        emptyList(),
                        source?.documentUris ?: setOf(module.uri),
                    )
                } else {
                    val sourceDependencies =
                        project.buildOrder(module.uri).mapTo(hashSetOf()) { it.name }
                    val inputs =
                        artifacts.filterKeys {
                            it !in project.modules || it in sourceDependencies
                        }
                    val key =
                        XdkDiagnosticIndex.Key(
                            module.name,
                            source.inputs.unaliased(),
                            inputs.mapValues { it.value.revision },
                        )
                    val build =
                        previous.builds[module.uri]?.takeIf { it.key == key }
                            ?: run {
                                val open = XdkDependencies(inputs.values.toList()).open()
                                val heard = ErrorList()
                                val errors = ErrorListener.cancellable(heard, cancelled)
                                val compilation = compileTree(source.freshCompilationInput(), open.repository, errors)
                                checkCurrent()
                                val semantics =
                                    if (compilation.succeeded() && !heard.hasSeriousErrors()) {
                                        compilation.compiledSemantics(open, errors, navigation = true)
                                    } else {
                                        null
                                    }
                                val navigation = semantics?.navigation
                                checkCurrent()
                                val declarations =
                                    XdkAst.declarationLocations(
                                        compilation.sourceTrees(),
                                        source.sourceUris,
                                    )
                                val fallback = Source("", source.uri(module.root))
                                val diagnostics =
                                    heard.errors.map {
                                        it.toDiagnostic(fallback, source.sourceUris, declarations)
                                    }
                                val artifact = semantics?.artifact
                                val items =
                                    if (artifact != null && artifact.module != module.name) {
                                        listOf(
                                            Diagnostic(
                                                location = Location(uri, 0, 0, 0, 0),
                                                severity = Diagnostic.Severity.ERROR,
                                                message =
                                                    "Expected module ${module.name}, found ${artifact.module}",
                                                code = Diagnostic.Codes.PROJECT_MODULE,
                                                source = Diagnostic.SOURCE,
                                            ),
                                        )
                                    } else {
                                        diagnostics + replacedLibraryNote(module, diagnostics)
                                    }
                                val validArtifact = artifact?.takeIf { it.module == module.name }
                                navigationBuilds[module.uri] =
                                    XdkNavigationIndex.Build(
                                        XdkNavigationIndex.Key(
                                            module.name,
                                            source.inputs.unaliased(),
                                            inputs.mapValues { it.value.revision },
                                        ),
                                        navigation?.takeIf { validArtifact != null },
                                        validArtifact,
                                    )
                                XdkDiagnosticIndex.Build(
                                    key,
                                    CompilationResult.withDiagnostics(
                                        uri,
                                        items,
                                        emptyList(),
                                        source.documentUris,
                                    ),
                                    artifact?.takeIf { it.module == module.name },
                                    // the module's tests, which the editors list without opening its files
                                    XdkTests.of(compilation.sourceTrees(), declarations),
                                )
                            }
                    builds[module.uri] = build
                    // a run that stops, as another takes its place, leaves the modules it compiled to the next one
                    if (build !== previous.builds[module.uri]) {
                        diagnosticCache.keep(module.uri, build)
                        navigationBuilds[module.uri]?.let { previousNavigation = navigationIndex.keep(previousNavigation, module.uri, it) }
                    }
                    build.artifact?.let { artifacts[module.name] = it }
                    build.result
                }
            }
        if (!isCurrent()) throw CancellationException()
        diagnosticCache.replace(XdkDiagnosticIndex.Snapshot(revision, results, builds.toMap()))
        navigationIndex.publish(previousNavigation, navigationBuilds)
        return results
    }

    fun navigation(): XdkWorkspaceNavigation? {
        val revision = revision()
        val previous = navigationIndex.snapshot()
        previous.navigation[revision]?.let {
            return if (isCurrent()) it else null
        }
        val (builds, latest) = navigationBuilds(previous) ?: return null
        val models = builds.values.flatMap { it.facts?.models.orEmpty() }
        val constants =
            builds.values
                .flatMap {
                    it.facts
                        ?.constants
                        .orEmpty()
                        .entries
                }.associate { it.toPair() }
        val declared = models.mapNotNull { model -> model.sourceName?.let { it to model.id } }.toMap()
        val aliases =
            models
                .flatMap { it.symbols }
                .distinctBy { it.id }
                .groupBy { symbol -> constants[symbol.id] ?: symbol.location() ?: symbol.id }
                .values
                .flatMap { group ->
                    val canonical =
                        group.firstOrNull { declared[it.declarationSource] == it.id.snapshot }
                            ?: group.first()
                    group.map { it.id to canonical.id }
                }.toMap()
        // Implicit package directories contribute synthetic, unnamed source views. Merge their
        // shared semantic facts, but only real source files can be workspace navigation targets.
        val views =
            SemanticModel
                .joined(models, aliases)
                .mapNotNull { model ->
                    model.sourceName?.let { uris.getValue(it) to model }
                }.toMap()
        if (!isCurrent()) return null
        val missing =
            project.modules.values
                .filter { module -> models.none { it.sourceName == module.root.path } }
                .mapTo(hashSetOf()) { it.uri }
        // a declaration's uses are in its module and the modules that depend on it, so one that fails elsewhere leaves
        // them whole
        val closed =
            if (missing.isEmpty()) {
                views.keys
            } else {
                views.keys
                    .groupBy(project::scope)
                    .filterKeys { scope -> scope != null && project.affected(scope).none(missing::contains) }
                    .values
                    .flatMapTo(hashSetOf()) { it }
            }
        val dependencySources =
            dependencies.modules.values
                .flatMap { it.declarations.values }
                .mapNotNull { it.sourceName }
                .distinct()
                .mapNotNull { name -> XdkSources.sourceUri(name)?.let { name to it } }
                .toMap()
        return XdkWorkspaceNavigation(views, revision, missing, closed, dependencySources).also {
            navigationIndex.publish(latest, builds, mapOf(revision to it))
        }
    }

    /**
     * Navigation may reuse exact detached builds; edit/refactoring proofs below reuse only the revision's compile. With
     * the builds, the index as they left it: each build that compiles is kept for the next run, should this one stop.
     */
    private fun navigationBuilds(
        previous: XdkNavigationIndex.Snapshot,
    ): Pair<Map<String, XdkNavigationIndex.Build>, XdkNavigationIndex.Snapshot>? {
        val artifacts = dependencies.modules.filterKeys { it !in project.modules }.toMutableMap()
        var latest = previous
        val builds =
            buildMap {
                project.buildOrder().forEach { module ->
                    checkCurrent()
                    val source = sources[module] ?: return@forEach
                    if (module.dependencies.any { it !in artifacts && it !in XdkLibraries.moduleNames }) return@forEach
                    val closure = project.buildOrder(module.uri).mapTo(hashSetOf()) { it.name }
                    val inputs = artifacts.filterKeys { it !in project.modules || it in closure }
                    val key = XdkNavigationIndex.Key(module.name, source.inputs.unaliased(), inputs.mapValues { it.value.revision })
                    val build =
                        previous.builds[module.uri]?.takeIf { it.key == key } ?: run {
                            val open = XdkDependencies(inputs.values.toList()).open()
                            val heard = ErrorList()
                            val errors = ErrorListener.cancellable(heard, cancelled)
                            val compilation = compileTree(source.freshCompilationInput(), open.repository, errors)
                            checkCurrent()
                            val semantics =
                                if (compilation.succeeded() && !heard.hasSeriousErrors() &&
                                    compilation.file()?.module?.name == module.name
                                ) {
                                    compilation.compiledSemantics(open, errors, navigation = true)
                                } else {
                                    null
                                }
                            checkCurrent()
                            if (semantics != null && !heard.hasSeriousErrors()) {
                                XdkNavigationIndex.Build(key, semantics.navigation, semantics.artifact)
                            } else {
                                XdkNavigationIndex.Build(key, null, null)
                            }.also { latest = navigationIndex.keep(latest, module.uri, it) }
                        }
                    put(module.uri, build)
                    build.artifact?.let { artifacts[module.name] = it }
                }
            }
        if (!isCurrent()) return null
        return builds to latest
    }

    private fun revision(): String {
        val bytes =
            ByteArrayOutputStream()
                .also { bytes ->
                    DataOutputStream(bytes).use { output ->
                        fun value(text: String) {
                            val utf8 = text.toByteArray(Charsets.UTF_8)
                            output.writeInt(utf8.size)
                            output.write(utf8)
                        }
                        project.buildOrder().forEach { module ->
                            value(module.name)
                            value(module.uri)
                            value(module.dependencies.sorted().joinToString("\u0000"))
                            value(
                                sources[module]
                                    ?.inputs
                                    ?.resources
                                    ?.revision
                                    .orEmpty(),
                            )
                        }
                        uris.toSortedMap().forEach { (source, uri) ->
                            value(source)
                            value(uri)
                        }
                        texts.toSortedMap().forEach { (path, text) ->
                            value(path)
                            value(text)
                        }
                        dependencies.modules.toSortedMap().forEach { (name, artifact) ->
                            value(name)
                            value(artifact.revision)
                        }
                    }
                }.toByteArray()
        return "graph:" +
            HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
    }

    fun symbols(query: String): List<SymbolInfo> = navigation()?.symbols(query).orEmpty()

    fun references(
        uri: String,
        line: Int,
        column: Int,
        includeDeclaration: Boolean,
    ): List<Location> = navigation()?.references(uri, line, column, includeDeclaration).orEmpty()

    /** [symbols], with the modules whose declarations it can't know; cancelled when a change of the sources overtakes it. */
    fun foundSymbols(query: String): Found<SymbolInfo> =
        current().let { navigation ->
            Found(
                navigation.symbols(query),
                project.modules.values
                    .filter { it.uri in navigation.missing }
                    .map { it.name },
            )
        }

    /**
     * The uses of the declaration whose name is at this position ([XdkWorkspaceNavigation.uses]), with the modules that may
     * have more: those that did not compile, of the ones that can use it, as those at the roots [incomplete] may, whose
     * imports are not all known. Cancelled when a change of the sources overtakes it.
     */
    fun foundUses(
        uri: String,
        line: Int,
        column: Int,
        incomplete: Set<File>,
    ): Found<Location> {
        val navigation = current()
        // any module can use a library's declaration; a workspace's, its module and those that depend on it
        val able = project.scope(uri)?.let(project::affected) ?: navigation.missing
        val unasked = project.modules.values.filter { it.uri in navigation.missing && (it.uri in able || it.root in incomplete) }
        return Found(navigation.uses(uri, line, column), unasked.map { it.name })
    }

    private fun current(): XdkWorkspaceNavigation = navigation() ?: throw CancellationException("The sources changed")

    fun referenceLenses(uri: String) = navigation()?.referenceLenses(uri).orEmpty()

    /**
     * Rename ordinary source methods and their complete compiler override family in this graph. A rename that also
     * changes the configured source modules is refused with [RenameRefused]: a [WorkspaceEdit] can't change them, and
     * only [renameProposal], which `xtc/rename` answers, carries them.
     */
    fun rename(
        uri: String,
        line: Int,
        column: Int,
        name: String,
    ): WorkspaceEdit? = plainRename(uri, line, column, name)?.edit

    /** [rename]'s proposal, which `textDocument/rename` answers with, and which also names its [XdkRenameProposal.outsideUses]. */
    fun plainRename(
        uri: String,
        line: Int,
        column: Int,
        name: String,
    ): XdkRenameProposal? =
        renameProposal(uri, line, column, name)?.also { proposal ->
            if (proposal.sourceModules != null) throw RenameRefused(SOURCE_MODULES_RENAME)
        }

    /**
     * The rename's proposal, or null when its proof refuses it. A rename that this graph can't prove, as while one of its
     * modules does not compile, is refused with an unproven [RenameRefused] that says why, and one whose sources changed
     * while it was proven with [RenameOvertaken]: its answer, an edit or a refusal, would be of sources that are no
     * longer there.
     */
    fun renameProposal(
        uri: String,
        line: Int,
        column: Int,
        name: String,
    ): XdkRenameProposal? {
        // the proof compiles the workspace before and after the edit, which with ecstasy's sources would run out of heap
        if (!fitsRename()) {
            throw RenameRefused(
                "A rename in a workspace that compiles ecstasy from its sources, as the XVM repository does, needs a " +
                    "language server heap of at least 2 GB, and this one has ${Runtime.getRuntime().maxMemory() shr 20} MB: " +
                    "choose the Adaptive memory policy, or a maximum heap of 2G or more, in the Ecstasy server's runtime settings.",
            )
        }
        return proven("rename") { renameProposal(it, uri, line, column, name) }
    }

    /**
     * The [operation]'s answer, a rename's or a move's, that [proof] makes of the compile of this query's sources before it
     * ([renameBase]), or null when the proof refuses it. One that this graph can't prove, as while one of its modules does
     * not compile, is refused with an unproven [RenameRefused] that says why, and one whose sources changed while it was
     * proven with [RenameOvertaken]: its answer, an edit or a refusal, would be of sources that are no longer there.
     */
    private fun proven(
        operation: String,
        proof: (XdkCodeActionCache.Base) -> XdkRenameProposal?,
    ): XdkRenameProposal? {
        var uncompiled: String? = null
        val proposal = renameBase(operation) { uncompiled = it }?.let(proof)
        (if (isCurrent()) uncompiled?.let { RenameRefused(it, unproven = true) } else RenameOvertaken())?.let { throw it }
        return proposal
    }

    /**
     * Compiles the revision's compile that a rename's proof starts from ([renameBase]), unless a request of the revision
     * already did: editors ask prepareRename as a rename starts, and the rename once its new name is typed, which then
     * compiles only after the edit. Nothing when a rename here would be refused for the heap.
     */
    fun prepareRename() {
        if (fitsRename()) revisionBase(revision())
    }

    private fun fitsRename(): Boolean = ECSTASY_MODULE !in project.replaced || XdkLibrarySources.fitsProofs()

    /**
     * The compile of this query's sources that a rename's proof starts from: the revision's, which code actions share
     * ([revisionBase]), when every module compiled in it, as the proof needs. Its facts are a repair's, which hold what a
     * rename's own compile holds and more. When a module did not compile in it, the sources are compiled here as a rename
     * compiled them before, which fails where a module does not compile, and the log says so; [failed] then gets what a
     * client is told of it, the modules that did not compile, or whose sources could not be read, for the [operation].
     */
    private fun renameBase(
        operation: String = "rename",
        failed: (String) -> Unit = {},
    ): XdkCodeActionCache.Base? {
        val base = revisionBase(revision())
        val missing = project.modules.keys - base?.artifacts?.keys.orEmpty()
        if (sources.size == project.modules.size && missing.isEmpty()) return base
        logger.info(
            "rename: the revision's compile has no artifact of {}, so the proof compiles the sources before the edit itself",
            missing.sorted().joinToString().ifEmpty { "a module whose sources it could not read" },
        )
        return build(texts).also {
            if (it == null) {
                val unread =
                    project.modules.values
                        .filterNot(sources::containsKey)
                        .map { module -> module.name }
                // the modules that reported errors, not those that did not compile only because one they import did not
                val reported = missing.filter { module -> base?.errors?.containsKey(module) == true }.ifEmpty { missing }
                failed(if (unread.isEmpty()) uncompiledRename(reported.sorted(), operation) else unreadRename(unread.sorted(), operation))
            }
        }
    }

    private fun renameProposal(
        base: XdkCodeActionCache.Base,
        uri: String,
        line: Int,
        column: Int,
        name: String,
    ): XdkRenameProposal? {
        val before = base.facts
        val source = XdkSources.file(uri)?.path ?: return null
        val model = before.models.singleOrNull { it.sourceName == source } ?: return null
        model.importAt(line, column)?.let { alias ->
            if (!XdkRename.identifier(name)) return null
            val text = texts.getValue(source)
            val replacements =
                (alias.uses + alias.declaration).distinct().map { range ->
                    XdkRename.Edit(
                        XdkRename.offset(text, range.start) ?: return null,
                        XdkRename.offset(text, range.end) ?: return null,
                        name,
                    )
                }
            val plan = XdkRename.Plan(texts, mapOf(source to replacements))
            val after = compile(plan.proposed, reuse = base) ?: return null
            if (!preservesBindings(before, after, plan)) return null
            return XdkRenameProposal(
                plan.workspaceEdit { uri },
                scope = renameScope(),
                unchangedSpellings = unchangedSpellings(alias.name, plan),
            )
        }
        val selected = model.symbolAt(line, column) ?: return null
        val occurrence = model.occurrenceAt(line, column) ?: return null
        val target =
            before.callables[SemanticModel.SourceLocation(source, occurrence.range)] ?: before.constants[selected.id] ?: return null
        val symbol =
            before.models
                .asSequence()
                .flatMap { it.symbols.asSequence() }
                .firstOrNull {
                    before.constants[it.id] in members(target) &&
                        it.declaration != null &&
                        it.declarationSource in texts
                } ?: selected.takeIf { target is ProofIdentity.Directory } ?: return null
        val declarationSource =
            (target as? ProofIdentity.Directory)?.path ?: symbol.declarationSource ?: return null
        if (
            target !is ProofIdentity.Directory &&
            (declarationSource !in texts || symbol.declaration == null)
        ) {
            return null
        }
        val targets =
            when {
                target is ProofIdentity.Parameter -> parameterFamily(before, target) ?: return null

                symbol.kind in
                    setOf(
                        SemanticModel.SymbolKind.TYPE,
                        SemanticModel.SymbolKind.PACKAGE,
                        SemanticModel.SymbolKind.MODULE,
                    ) -> setOf(target)

                symbol.kind in
                    setOf(SemanticModel.SymbolKind.METHOD, SemanticModel.SymbolKind.PROPERTY) &&
                    SemanticModel.Modifier.STATIC in symbol.modifiers &&
                    symbol.name != "construct" -> setOf(target)

                symbol.kind == SemanticModel.SymbolKind.PROPERTY -> propertyFamily(before, target) ?: return null

                symbol.kind == SemanticModel.SymbolKind.METHOD -> methodFamily(before, target) ?: return null

                else -> return null
            }
        val ids = before.constants.filterValues { members(it).all(targets::contains) }.keys
        val renamed = XdkRename.plan(before, texts, source, line, column, name, ids) ?: return null
        val file = File(declarationSource)
        val renamedModule =
            project.modules.values.singleOrNull {
                it.root == file && symbol.kind == SemanticModel.SymbolKind.MODULE
            }
        val moduleName =
            renamedModule?.let {
                if (it.name.substringBefore('.') != symbol.name) return null
                name + it.name.removePrefix(symbol.name)
            }
        if (
            renamedModule != null &&
            (
                (moduleName != renamedModule.name && moduleName in project.modules) ||
                    moduleName in XdkLibraries.moduleNames
            )
        ) {
            return null
        }
        val moves =
            if (target is ProofIdentity.Directory && name != symbol.name) {
                XdkSourceMoves.directory(
                    file,
                    name,
                    texts,
                    sources.values.flatMap { it.inputs.directories }.toSet(),
                ) ?: return null
            } else if (
                symbol.kind in
                setOf(
                    SemanticModel.SymbolKind.TYPE,
                    SemanticModel.SymbolKind.PACKAGE,
                    SemanticModel.SymbolKind.MODULE,
                ) && name != symbol.name && file.nameWithoutExtension == symbol.name
            ) {
                XdkSourceMoves.plan(
                    file,
                    name,
                    texts,
                    sources.values.flatMap { it.inputs.directories }.toSet(),
                ) ?: return null
            } else {
                XdkSourceMoves()
            }
        val graph =
            if (renamedModule == null) {
                project
            } else {
                XdkProject(
                    project.modules.values.map { module ->
                        XdkSourceModule(
                            if (module === renamedModule) {
                                requireNotNull(moduleName)
                            } else {
                                module.name
                            },
                            File(moves.paths[module.root.path] ?: module.root.path)
                                .toURI()
                                .toString(),
                            module.dependencies.mapTo(linkedSetOf()) {
                                if (it == renamedModule.name) requireNotNull(moduleName) else it
                            },
                            module.resourceRoots,
                        )
                    },
                )
            }
        val plan = XdkRename.Plan(texts, renamed.edits, moves.paths)
        // the revision's compile serves only an edit of the same graph's sources where they are
        if (moves.paths.isNotEmpty() || graph !== project) {
            logger.info(
                "rename: the edit {}, so the proof compiles every module after it",
                if (graph === project) "moves sources" else "renames a module",
            )
        }
        val after = compile(plan.proposed, moves = moves.paths, graph = graph, reuse = base) ?: return null
        if (!preservesBindings(before, after, plan)) return null
        return XdkRenameProposal(
            plan.workspaceEdit(
                renames =
                    moves.resources.entries.associate { (from, to) ->
                        // Directory URIs must have the same shape even before the destination
                        // exists.
                        (uris[from] ?: File(from).toURI().toString().removeSuffix("/")) to
                            File(to).toURI().toString().removeSuffix("/")
                    },
            ) { uris.getValue(it) },
            graph.modules.values.toList().takeIf {
                renamedModule != null && !discoverImports && !project.sameConfiguration(graph)
            },
            project.modules.values.toList().takeIf {
                renamedModule != null && !discoverImports && !project.sameConfiguration(graph)
            },
            renameScope(),
            listOfNotNull(outsideUses(before, symbol.name, targets)),
            unchangedSpellings(symbol.name, plan),
        )
    }

    /** [XdkRenameSpellings.note] on the spellings of [name] in the modules whose sources [plan] edits. */
    private fun unchangedSpellings(
        name: String,
        plan: XdkRename.Plan,
    ): String? {
        val reached =
            sources.values.filter { module ->
                module.inputs.text.keys
                    .any { it.path in plan.edits }
            }
        return XdkRenameSpellings.note(
            name,
            reached.flatMap { it.inputs.text.entries }.associate { it.key.path to it.value },
            plan.edits,
        )
    }

    /**
     * [name], when modules outside the workspace may use one of the [changed] declarations without the server knowing
     * of them: other modules can name it, and no module outside the workspace folders consumes its module, directly or
     * through others, in a graph that is not a Gradle model's, which holds every module of its composite build. Null
     * when every module that can use them is in the graph, as a rename or safe delete then covers them all.
     */
    private fun outsideUses(
        facts: CompilerRenameFacts,
        name: String,
        changed: Collection<ProofIdentity>,
    ): String? {
        if (composite) return null
        val folders = discoveryFolders.map { it.toPath() }
        val outside =
            project.modules.values
                .filter { module -> folders.none(module.root.canonicalFile.toPath()::startsWith) }
                .mapTo(hashSetOf()) { it.uri }

        // whether no module outside the workspace consumes the module of [source]
        fun unconsumed(source: String) =
            project.scope(File(source))?.let { scope -> project.affected(scope).none { it != scope && it in outside } } == true
        return name.takeIf { changed.mapNotNull { exposedSource(facts, it) }.any(::unconsumed) }
    }

    /** The source of [identity]'s declaration, when modules other than its own can name it. */
    private fun exposedSource(
        facts: CompilerRenameFacts,
        identity: ProofIdentity,
    ): String? =
        when (identity) {
            is ProofIdentity.Source -> identity.location.sourceName?.takeIf { identity.location in facts.exposed }

            is ProofIdentity.Parameter -> exposedSource(facts, identity.method)

            // an implicit package, which no file declares, has no modifier to hide it
            is ProofIdentity.Directory -> identity.path

            else -> null
        }

    /**
     * Complete transaction for hosts that persist the graph with the requested resource moves, or null when its proof
     * refuses it. As a rename ([renameProposal]), a move that this graph can't prove, as while one of its modules does not
     * compile, is refused with an unproven [RenameRefused] that says why, and one whose sources changed while it was
     * proven with [RenameOvertaken].
     */
    fun renameFilesProposal(requested: Map<String, String>): XdkRenameProposal? {
        val operations = moveOperations(requested)
        return when {
            operations == null -> null

            operations.isEmpty() -> XdkRenameProposal(WorkspaceEdit(emptyMap(), versioned = true))

            // a file renamed where it is, as its type, module or package with it; any other operation moves what it names
            else ->
                proven(if (operations.all { (from, to) -> from.parentFile == to.parentFile }) "rename" else "move") {
                    renameFilesProposal(it, operations)
                }
        }
    }

    /**
     * The [requested] moves of files and folders, as child-first operations ([XdkMoveOperations.ordered]) without those
     * that move nothing, or null when one of them can't be made: of a path that is not a file, to a destination that
     * another takes, that exists, that is no folder's child, or within what it moves, or of a symbolic link.
     */
    private fun moveOperations(requested: Map<String, String>): Map<File, File>? {
        val files =
            requested.entries.mapNotNull { (from, to) ->
                XdkSources.file(from)?.let { file -> XdkSources.file(to)?.let { file to it } }
            }
        return files
            .takeIf { it.size == requested.size }
            ?.toMap()
            ?.filter { (from, to) -> from != to }
            ?.let(XdkMoveOperations::ordered)
            ?.takeIf { operations ->
                operations.values.distinct().size == operations.size && operations.none { (from, to) -> unmovable(from, to) }
            }
    }

    /** Whether [from] can't move to [to], as [moveOperations] says. */
    private fun unmovable(
        from: File,
        to: File,
    ): Boolean =
        !from.exists() ||
            !to.parentFile.isDirectory ||
            to.exists() ||
            Files.isSymbolicLink(from.toPath()) ||
            (from.isDirectory && from.walkTopDown().any { Files.isSymbolicLink(it.toPath()) }) ||
            to.toPath().startsWith(from.toPath())

    /** [renameFilesProposal]'s proof of the ordered [operations], from [base], the compile of the sources before them. */
    private fun renameFilesProposal(
        base: XdkCodeActionCache.Base,
        operations: Map<File, File>,
    ): XdkRenameProposal? {
        val before = base.facts
        val directories = sources.values.flatMap { it.inputs.directories }.toSet()
        val rootOperations =
            operations.filter { (from, to) ->
                from.parentFile != to.parentFile && project.modules.values.any { it.root == from }
            }
        val rootRenames =
            rootOperations.map { (from, to) ->
                if (to.extension != "x") return null
                XdkRename.fileNamePlan(before, texts, from.path, from.nameWithoutExtension, to.nameWithoutExtension) ?: return null
            }
        val rootMoves =
            rootOperations.map { (from, to) ->
                // Discovery persists no resource roots and finds a root only under its folders. A moved root must use
                // no resources and stay where the walk finds it, so that the proof's graph is the one discovery builds.
                if (discoverImports) {
                    val module = project.modules.values.first { it.root == from }
                    if (sources[module]
                            ?.inputs
                            ?.text
                            ?.values
                            ?.any(XdkLexical::mayUseResources) != false ||
                        !XdkWorkspaceDiscovery.includes(discoveryFolders, to, discoveryExclusions)
                    ) {
                        return null
                    }
                }
                XdkSourceMoves.plan(from, to, texts, directories) ?: return null
            }
        val typeOperations =
            operations
                .filter { (from, to) ->
                    from.isFile && from.parentFile != to.parentFile && from.path in texts &&
                        project.modules.values.none { it.root == from }
                }
        val typeMove =
            XdkTypeMoves.plan(before, typeOperations, texts, directories, project) ?: return null
        val proposals =
            operations
                .map { (from, to) ->
                    if (from.parentFile != to.parentFile) return@map null
                    val selected =
                        before.models
                            .asSequence()
                            .flatMap { model ->
                                model.symbols.asSequence().mapNotNull { symbol ->
                                    val directory =
                                        (before.constants[symbol.id] as? ProofIdentity.Directory)
                                            ?.path == from.path
                                    val declaration =
                                        symbol.declarationSource == from.path &&
                                            symbol.name == from.nameWithoutExtension &&
                                            symbol.kind in
                                            setOf(
                                                SemanticModel.SymbolKind.TYPE,
                                                SemanticModel.SymbolKind.PACKAGE,
                                                SemanticModel.SymbolKind.MODULE,
                                            )
                                    when {
                                        declaration && symbol.declaration != null -> {
                                            Triple(
                                                uris[from.path] ?: from.toURI().toString(),
                                                symbol.declaration.start,
                                                symbol.name,
                                            )
                                        }

                                        directory -> {
                                            model.occurrences
                                                .firstOrNull { it.symbol == symbol.id }
                                                ?.let {
                                                    Triple(
                                                        uris[model.sourceName]
                                                            ?: return@mapNotNull null,
                                                        it.range.start,
                                                        symbol.name,
                                                    )
                                                }
                                        }

                                        else -> null
                                    }
                                }
                            }.firstOrNull() ?: return@map null
                    val name = if (from.isDirectory) to.name else to.nameWithoutExtension
                    if (from.isFile && to.extension != "x") return null
                    val proposal =
                        renameProposal(
                            base,
                            selected.first,
                            selected.second.line,
                            selected.second.column,
                            name,
                        ) ?: return null
                    if (
                        proposal.edit.renames.none { (old, new) ->
                            XdkSources.file(old) == from && XdkSources.file(new) == to
                        }
                    ) {
                        return null
                    }
                    proposal
                }.filterNotNull()
        val allMoves =
            buildList {
                operations.entries.mapTo(this) { it.key to it.value }
                proposals
                    .flatMap { it.edit.renames.entries }
                    .mapTo(this) { (from, to) ->
                        requireNotNull(XdkSources.file(from)) to requireNotNull(XdkSources.file(to))
                    }
                (listOf(typeMove.resources) + rootMoves.map { it.resources })
                    .flatMap { it.entries }
                    .mapTo(this) { File(it.key) to File(it.value) }
            }
        if (allMoves.groupBy({ it.first }, { it.second }).values.any { it.distinct().size > 1 }) {
            return null
        }
        val resources = XdkMoveOperations.ordered(allMoves.toMap()) ?: return null
        val movedInputs = XdkMoveInputs.capture(resources.keys, cancelled) ?: return null

        // A destination module may acquire its first resource expression with an incoming type.
        // Capture its configured lookup roots too, even when its original sources used none.
        fun captureResources(): Map<XdkSourceModule, XdkResources>? =
            try {
                project.modules.values.associateWith { module ->
                    XdkResources.capture(module.root, module.resourceFiles, texts.values, cancelled)
                }
            } catch (_: IOException) {
                null
            }
        val resourceSnapshots = captureResources() ?: return null
        val paths =
            (texts.keys.map(::File) + directories)
                .mapNotNull { file ->
                    val move =
                        resources.entries.firstOrNull { (from, _) ->
                            file == from || file.toPath().startsWith(from.toPath())
                        } ?: return@mapNotNull null
                    file.path to
                        move.value
                            .toPath()
                            .resolve(move.key.toPath().relativize(file.toPath()))
                            .toString()
                }.toMap()
        if (paths.isEmpty() || paths.values.distinct().size != paths.size) return null
        val names =
            project.buildOrder().associate { module ->
                val destination = operations[module.root]
                module.name to
                    if (
                        destination != null &&
                        destination.nameWithoutExtension != module.root.nameWithoutExtension
                    ) {
                        destination.nameWithoutExtension +
                            module.name.removePrefix(module.root.nameWithoutExtension)
                    } else {
                        module.name
                    }
            }
        if (names.values.distinct().size != names.size ||
            names.any { (before, after) -> before != after && after in XdkLibraries.moduleNames }
        ) {
            return null
        }
        val graph =
            try {
                XdkProject(
                    project.buildOrder().map { module ->
                        XdkSourceModule(
                            names.getValue(module.name),
                            File(paths[module.root.path] ?: module.root.path).toURI().toString(),
                            (module.dependencies + typeMove.dependencies[module.name].orEmpty()).mapTo(linkedSetOf()) { names[it] ?: it },
                            (
                                module.resourceFiles ?: sources[module]?.inputs?.resources?.roots?.takeIf {
                                    // a configured graph keeps a moved root's resource roots; discovery deduces them again
                                    !discoverImports &&
                                        File(paths[module.root.path] ?: module.root.path).parentFile != module.root.parentFile
                                }
                            )?.map { resource ->
                                val move =
                                    resources.entries.firstOrNull {
                                        resource.toPath().startsWith(it.key.toPath())
                                    }
                                (
                                    move
                                        ?.value
                                        ?.toPath()
                                        ?.resolve(move.key.toPath().relativize(resource.toPath()))
                                        ?.toFile() ?: resource
                                ).toURI()
                                    .toString()
                            },
                        )
                    },
                )
            } catch (_: IllegalArgumentException) {
                return null
            }
        val renamed =
            proposals
                .flatMap { it.edit.changes.entries }
                .groupBy({ requireNotNull(XdkSources.file(it.key)).path }, { it.value })
                .mapValues { (path, changes) ->
                    val text = texts[path] ?: return null
                    changes
                        .flatten()
                        .distinct()
                        .map { edit ->
                            XdkRename.Edit(
                                XdkRename.offset(
                                    text,
                                    SemanticModel.Position(
                                        edit.range.start.line,
                                        edit.range.start.column,
                                    ),
                                ) ?: return null,
                                XdkRename.offset(
                                    text,
                                    SemanticModel.Position(
                                        edit.range.end.line,
                                        edit.range.end.column,
                                    ),
                                ) ?: return null,
                                edit.newText,
                            )
                        }.sortedBy { it.start }
                        .also { ordered ->
                            if (
                                ordered.zipWithNext().any { (first, next) ->
                                    first.end > next.start
                                }
                            ) {
                                return null
                            }
                        }
                }

        fun planned(move: XdkTypeMoves.Proposal): XdkRename.Plan? {
            val edits =
                buildSet {
                    addAll(renamed.entries)
                    rootRenames.flatMapTo(this) { it.edits.entries }
                    addAll(move.edits.entries)
                }.groupBy({ it.key }, { it.value })
                    .mapValues { (_, edits) -> edits.flatten().distinct().sortedWith(compareBy({ it.start }, { it.end })) }
            if (edits.values.any { !XdkRename.disjoint(it) }) return null
            return XdkRename.Plan(texts, edits, paths, qualifications = move.qualifications, imports = move.imports)
        }

        fun compiled(
            plan: XdkRename.Plan,
            failed: (List<ErrorListener.ErrorInfo>) -> Unit = {},
        ): CompilerRenameFacts? {
            val resourceMoves =
                XdkResourceMoves(resources.mapKeys { it.key.path }.mapValues { it.value.path }, plan.edits.keys, movedInputs.entries)
            return compile(
                plan.proposed,
                moves = paths,
                graph = graph,
                resourceMoves = resourceMoves,
                resourceSnapshots = resourceSnapshots,
                failed = failed,
            )
        }

        // A qualifier's first name can be a property or a local where a reference stands, which hides the package it
        // should name, and the compiler rejects the reference. Such a file imports the moved type instead of
        // qualifying it, and the whole move is proven again, until it compiles or no further file needs the import.
        fun proven(importing: Set<String>): Triple<XdkTypeMoves.Proposal, XdkRename.Plan, CompilerRenameFacts>? {
            val move =
                if (importing.isEmpty()) typeMove else XdkTypeMoves.plan(before, typeOperations, texts, directories, project, importing)
            val plan = move?.let(::planned) ?: return null
            val errors = mutableListOf<ErrorListener.ErrorInfo>()
            compiled(plan, errors::addAll)?.let { return Triple(move, plan, it) }
            val shadowed = importing + XdkTypeMoves.shadowed(move, plan, errors)
            return if (shadowed.size > importing.size) proven(shadowed) else null
        }
        val (move, plan, after) = proven(emptySet()) ?: return null
        if (!move.provesDestinations(after) || !preservesBindings(before, after, plan, graph)) return null
        // the moved inputs' bytes, and the resources that the modules read, changed on disk while the move was proven
        if (!movedInputs.isCurrent(cancelled) || resourceSnapshots != captureResources()) throw RenameOvertaken()
        val replacement = !discoverImports && !project.sameConfiguration(graph)
        // a moved type, or a module root renamed as it moves, has another qualified name; a file renamed where it is
        // renames its type, module or package, as its proposal says
        val moved =
            typeOperations.keys + rootOperations.filter { (from, to) -> from.nameWithoutExtension != to.nameWithoutExtension }.keys
        val outside =
            proposals.flatMap { it.outsideUses } +
                moved.mapNotNull { file ->
                    declaredIn(before, file)?.let { (name, identity) -> outsideUses(before, name, listOf(identity)) }
                }
        return XdkRenameProposal(
            plan.workspaceEdit(
                renames =
                    resources.entries.associate { (from, to) ->
                        from.toURI().toString().removeSuffix("/") to to.toURI().toString().removeSuffix("/")
                    },
            ) { uris.getValue(it) },
            graph.modules.values
                .toList()
                .takeIf { replacement },
            project.modules.values
                .toList()
                .takeIf { replacement },
            renameScope(),
            outside.distinct(),
        )
    }

    /** The type, package or module that [file] declares under its own name, and its identity, as [facts] have it. */
    private fun declaredIn(
        facts: CompilerRenameFacts,
        file: File,
    ): Pair<String, ProofIdentity>? =
        facts.models
            .asSequence()
            .flatMap { it.symbols.asSequence() }
            .firstOrNull { symbol ->
                symbol.declarationSource == file.path &&
                    symbol.declaration != null &&
                    symbol.name == file.nameWithoutExtension &&
                    symbol.kind in setOf(SemanticModel.SymbolKind.TYPE, SemanticModel.SymbolKind.PACKAGE, SemanticModel.SymbolKind.MODULE)
            }?.let { symbol -> facts.constants[symbol.id]?.let { symbol.name to it } }

    private fun renameScope(): XdkRenameScope =
        XdkRenameScope(
            if (discoverImports) {
                XdkRenameScope.Boundary.DISCOVERED_GRAPH
            } else {
                XdkRenameScope.Boundary.CONFIGURED_GRAPH
            },
            project.buildOrder(),
            uris.values.sorted(),
            revision(),
        )

    private fun preservesBindings(
        before: CompilerRenameFacts,
        after: CompilerRenameFacts,
        plan: XdkRename.Plan,
        graph: XdkProject = project,
    ): Boolean {
        // Compilation still checks the complete graph; a module whose sources the edit leaves as they were, and that
        // uses none of what it changes (XdkMemberUseTracker), keeps the revision's compile, as it compiles alike, and its
        // facts then compare as they were. Binding/dispatch equivalence is needed
        // for every edited module and its transitive consumers; independent roots have identical
        // inputs and no path to an edited declaration. Unsupported dynamic bindings in those
        // unrelated roots must not veto an otherwise proven edit.
        val affected =
            (plan.edits.keys + plan.moves.keys)
                .mapNotNull { project.scope(it) }
                .flatMapTo(linkedSetOf(), project::affected) +
                plan.moves.values
                    .mapNotNull { graph.scope(it) }
                    .flatMap(graph::affected)
        val movedScopes =
            affected.mapTo(linkedSetOf()) { scope ->
                val path = requireNotNull(XdkSources.file(scope)).path
                File(plan.moves[path] ?: path).toURI().toString()
            }
        // Independent source graphs may share resources, so compare resource values across every
        // module even when their declaration/dispatch proof can stay scoped to source consumers.
        return (plan.moves.isEmpty() || XdkRename.preservesResources(before, after, plan)) &&
            XdkRename.preservesBindings(before.within(affected), after.within(movedScopes), plan)
    }

    /** Makes the revision's compile that code actions share ([revisionBase]), unless a request already made it. */
    fun prepareCodeActions() {
        revisionBase(revision())
    }

    /**
     * Candidate syntax is insufficient: every edit must compile and preserve all existing bindings. A quick
     * fix names the request's [diagnostics] it resolves, those overlapping the code it repairs, so editors
     * can offer it on the problem itself. [compiled] gets the module compiles it ran, also when it is cancelled.
     */
    fun codeActions(
        uri: String,
        range: Range,
        diagnostics: List<Diagnostic> = emptyList(),
        kinds: Set<CodeActionKind> = CodeActionKind.entries.toSet(),
        compiled: (CodeActionCompiles) -> Unit = {},
    ): List<CodeAction> {
        val start = compiles
        // the compiles of the revision's compile, when this request made it, rather than found it in the cache
        val made = AtomicReference<Int?>()
        try {
            return answer(uri, range, diagnostics, kinds, made)
        } finally {
            val base = made.get()
            compiled(CodeActionCompiles(base ?: 0, compiles - start - (base ?: 0), base == null))
        }
    }

    private fun answer(
        uri: String,
        range: Range,
        diagnostics: List<Diagnostic>,
        kinds: Set<CodeActionKind>,
        made: AtomicReference<Int?>,
    ): List<CodeAction> {
        fun resolved(target: SemanticModel.Range) =
            diagnostics.filter {
                val at = it.location
                SemanticModel.Position(at.endLine, at.endColumn) >= target.start &&
                    SemanticModel.Position(at.startLine, at.startColumn) <= target.end
            }
        val source = XdkSources.file(uri)?.path ?: return emptyList()
        val text = texts[source] ?: return emptyList()

        // a refactoring's plan for this source, with the relocation it may make, and the code action's edit of it
        fun sourcePlan(
            edits: List<XdkRename.Edit>,
            relocation: XdkRename.Relocation? = null,
        ) = XdkRename.Plan(texts, mapOf(source to edits), relocations = relocation?.let { mapOf(source to listOf(it)) }.orEmpty())

        fun sourceEdit(plan: XdkRename.Plan) = WorkspaceEdit(mapOf(uri to plan.textEdits(source)), versioned = true)
        // The requests of one revision share its compile and its import cleanup.
        val revision = revision()
        val base = revisionBase(revision, made::set) ?: return emptyList()
        val before = base.facts
        val complete =
            before.models.all { it.status == SemanticModel.Status.COMPLETE } &&
                project.modules.values.all { module ->
                    before.models.any { it.sourceName == module.root.path }
                }
        val quickFixes = CodeActionKind.QUICKFIX in kinds
        val actions =
            if (!complete) {
                if (quickFixes) autoImports(uri, source, text, range, before, revision, ::resolved) else emptyList()
            } else if (CodeActionKind.SOURCE !in kinds && CodeActionKind.SOURCE_ORGANIZE_IMPORTS !in kinds) {
                emptyList()
            } else {
                // Both kinds come from the same removal proofs, so a revision proves the cleanup once, for both.
                actionCache
                    .imports(revision, source) {
                        fun proved(candidate: XdkImports.Candidate): CodeAction? {
                            checkCurrent()
                            val plan = sourcePlan(candidate.edits)
                            val after = compile(plan.proposed, reuse = base) ?: return null
                            if (!XdkRename.preservesBindings(before, after, plan)) return null
                            return CodeAction(
                                candidate.title,
                                candidate.kind,
                                edit = sourceEdit(plan),
                            )
                        }
                        val imports = XdkImports.imports(text)
                        val removals =
                            XdkImports.removals(text, imports).mapNotNull { (import, candidate) ->
                                proved(candidate)?.let { import to it }
                            }
                        // Organize imports removes every import proved unused on its own and sorts the rest;
                        // when the removals do not prove together, it only sorts.
                        val unused = removals.map { it.first }.toSet()
                        val organized =
                            XdkImports.organize(text, imports, unused)?.let(::proved)
                                ?: if (unused.isEmpty()) null else XdkImports.organize(text, imports, emptySet())?.let(::proved)
                        (listOfNotNull(organized) + removals.map { it.second }).also { checkCurrent() }
                    }.filter { it.kind in kinds }
            }
        val missing =
            if (complete || !quickFixes) {
                emptyList()
            } else {
                before.missingMethods
                    .filter { it.selected(source, range) }
                    .distinctBy { Triple(it.destination, it.declaration, it.insertion) }
                    .take(8)
                    .mapNotNull { candidate ->
                        checkCurrent()
                        val destination = candidate.destination.sourceName ?: return@mapNotNull null
                        val targetText = texts[destination] ?: return@mapNotNull null
                        if (!Files.isWritable(File(destination).toPath())) return@mapNotNull null
                        val importSource = candidate.importSource ?: destination
                        val importText = texts[importSource] ?: return@mapNotNull null
                        val edit = candidate.edit(targetText, importText) ?: return@mapNotNull null
                        val changes =
                            listOf(destination to listOf(edit.member), importSource to edit.imports)
                                .filter { it.second.isNotEmpty() }
                                .groupBy({ it.first }, { it.second })
                                .mapValues { (_, edits) -> edits.flatten() }
                        if (changes.keys.any { it !in uris || !Files.isWritable(File(it).toPath()) }) return@mapNotNull null
                        val plan = XdkRename.Plan(texts, changes)
                        val after = shared(revision, plan.proposed) ?: return@mapNotNull null
                        if (!XdkRename.preservesKnownBindings(before, after, plan) || !candidate.bindsNewMethod(after, plan, edit.member)) {
                            return@mapNotNull null
                        }
                        CodeAction(
                            candidate.title,
                            CodeActionKind.QUICKFIX,
                            diagnostics = resolved(candidate.callee.range),
                            edit = WorkspaceEdit(changes.keys.associate { uris.getValue(it) to plan.textEdits(it) }, versioned = true),
                        )
                    }
            }
        val declarations =
            if (complete || !quickFixes) {
                emptyList()
            } else {
                // Header and body attempts to have separate snapshot identities for the same source.
                before.models
                    .filter { it.sourceName == source }
                    .flatMap { model -> XdkMissingDeclarations.candidates(text, range, model, before) }
                    .distinct()
                    .mapNotNull { candidate ->
                        checkCurrent()
                        if (!Files.isWritable(File(source).toPath())) return@mapNotNull null
                        val plan = sourcePlan(listOf(candidate.edit))
                        val after = shared(revision, plan.proposed, Proof.REPAIR) ?: return@mapNotNull null
                        if (!XdkRename.preservesKnownBindings(before, after, plan) || !candidate.proves(after, plan)) {
                            return@mapNotNull null
                        }
                        CodeAction(
                            candidate.title,
                            CodeActionKind.QUICKFIX,
                            diagnostics = resolved(candidate.use.range),
                            edit = sourceEdit(plan),
                        )
                    }
            }
        val rewrites = CodeActionKind.REFACTOR_REWRITE in kinds
        val extracts = CodeActionKind.REFACTOR_EXTRACT in kinds
        val inlines = CodeActionKind.REFACTOR_INLINE in kinds
        val members =
            XdkMemberActions.actions(before.memberActions.takeIf { rewrites }.orEmpty(), source, range).mapNotNull { candidate ->
                checkCurrent()
                val edit = candidate.edit(text) ?: return@mapNotNull null
                val plan = sourcePlan(edit.all)
                val after = shared(revision, plan.proposed) ?: return@mapNotNull null
                if (
                    !XdkRename.preservesMemberAdditions(
                        before,
                        after,
                        plan,
                        candidate.members,
                        edit.member,
                    )
                ) {
                    return@mapNotNull null
                }
                CodeAction(
                    candidate.title,
                    // The class may be valid until constructed, and a construction diagnostic can
                    // be elsewhere. This is a class intention, not a diagnostic-attached quick fix.
                    CodeActionKind.REFACTOR_REWRITE,
                    edit = sourceEdit(plan),
                )
            }
        val extraction =
            if (complete && extracts) {
                XdkLocalExtraction.candidate(text, range)?.let { candidate ->
                    checkCurrent()
                    val plan =
                        sourcePlan(candidate.edits, candidate.relocation)
                    val after = shared(revision, plan.proposed) ?: return@let null
                    if (!XdkRename.preservesKnownBindings(before, after, plan)) return@let null
                    CodeAction(
                        candidate.title,
                        CodeActionKind.REFACTOR_EXTRACT,
                        edit = sourceEdit(plan),
                    )
                }
            } else {
                null
            }
        val inline =
            if (complete && inlines) {
                before.models.singleOrNull { it.sourceName == source }?.let { model ->
                    XdkLocalInline.candidate(text, range, model, before)?.let { candidate ->
                        checkCurrent()
                        val plan =
                            sourcePlan(candidate.edits, candidate.relocation)
                        val after = shared(revision, plan.proposed, Proof.REPAIR) ?: return@let null
                        if (candidate.expression != null &&
                            !XdkRename.preservesRelocatedType(before, after, plan, candidate.expression)
                        ) {
                            return@let null
                        }
                        if (!XdkRename.preservesLocalRemoval(before, after, plan, candidate.removed)) return@let null
                        CodeAction(
                            candidate.title,
                            CodeActionKind.REFACTOR_INLINE,
                            edit = sourceEdit(plan),
                        )
                    }
                }
            } else {
                null
            }
        val memberInline =
            if (complete && inlines) {
                before.models.singleOrNull { it.sourceName == source }?.let { model ->
                    XdkMemberInline.candidate(text, range, model, before)?.let { candidate ->
                        checkCurrent()
                        val plan = sourcePlan(listOf(candidate.edit))
                        val after = shared(revision, plan.proposed, Proof.REPAIR) ?: return@let null
                        if (!XdkRename.preservesMemberInline(before, after, plan, candidate)) return@let null
                        CodeAction(
                            candidate.title,
                            CodeActionKind.REFACTOR_INLINE,
                            edit = sourceEdit(plan),
                        )
                    }
                }
            } else {
                null
            }
        val memberRemoval =
            if (complete && inlines) {
                before.models.singleOrNull { it.sourceName == source }?.let { model ->
                    XdkMemberInline.everyUse(text, range, model, before)?.let { candidate ->
                        checkCurrent()
                        val plan = sourcePlan(candidate.edits)
                        val after = shared(revision, plan.proposed, Proof.REPAIR) ?: return@let null
                        if (!XdkRename.preservesMemberRemoval(before, after, plan, candidate)) return@let null
                        CodeAction(
                            candidate.title,
                            CodeActionKind.REFACTOR_INLINE,
                            edit = sourceEdit(plan),
                        )
                    }
                }
            } else {
                null
            }
        val removal =
            if (complete && rewrites) {
                before.models.singleOrNull { it.sourceName == source }?.let { model ->
                    XdkLocalRemoval.candidate(text, range, model, before.removableLocals)?.let { candidate ->
                        checkCurrent()
                        val plan = sourcePlan(listOf(candidate.edit))
                        val after = shared(revision, plan.proposed) ?: return@let null
                        if (!XdkRename.preservesLocalRemoval(before, after, plan, candidate.removed)) return@let null
                        CodeAction(
                            "Remove unused local variable",
                            CodeActionKind.REFACTOR_REWRITE,
                            edit = sourceEdit(plan),
                        )
                    }
                }
            } else {
                null
            }
        val safeDelete =
            if (complete && rewrites) {
                before.models.singleOrNull { it.sourceName == source }?.let { model ->
                    XdkSafeDelete.candidate(text, range, model, before)?.let { candidate ->
                        checkCurrent()
                        val plan = sourcePlan(listOf(candidate.edit))
                        val after = shared(revision, plan.proposed) ?: return@let null
                        if (!XdkRename.preservesSafeDelete(before, after, plan, candidate)) return@let null
                        // A public member's consumers are the configured modules', which the title names.
                        val modules = project.modules.keys.sorted()
                        CodeAction(
                            if (candidate.private) {
                                "Safely delete private member '${candidate.name}'"
                            } else {
                                "Safely delete member '${candidate.name}', unused in " +
                                    modules.dropLast(1).joinToString(", ").ifEmpty { null }.let { first ->
                                        if (first == null) modules.last() else "$first and ${modules.last()}"
                                    }
                            },
                            CodeActionKind.REFACTOR_REWRITE,
                            edit = sourceEdit(plan),
                            outsideUses = outsideUses(before, candidate.name, listOf(candidate.identity)),
                        )
                    }
                }
            } else {
                null
            }
        val method =
            if (complete && extracts) {
                before.models.singleOrNull { it.sourceName == source }?.let { model ->
                    XdkMethodExtraction.candidate(text, range, model, before.extraction)?.let { candidate ->
                        checkCurrent()
                        val plan =
                            sourcePlan(candidate.edits, candidate.relocation)
                        val after = shared(revision, plan.proposed, Proof.REPAIR) ?: return@let null
                        if (!XdkRename.preservesMethodExtraction(before, after, plan, candidate)) return@let null
                        CodeAction(
                            if (candidate.statements) "Extract statements to private method" else "Extract expression to private method",
                            CodeActionKind.REFACTOR_EXTRACT,
                            edit = sourceEdit(plan),
                        )
                    }
                }
            } else {
                null
            }
        return if (isCurrent()) {
            buildList {
                addAll(
                    before.models
                        .filter { CodeActionKind.SOURCE in kinds && it.sourceName == source && Files.isWritable(File(source).toPath()) }
                        .flatMap { XdkDocumentation.actions(uri, text, range, it) }
                        .distinct(),
                )
                addAll(actions)
                addAll(missing)
                addAll(declarations)
                addAll(members)
                addAll(
                    listOfNotNull(
                        extraction,
                        inline,
                        memberInline,
                        memberRemoval,
                        removal,
                        safeDelete,
                        method,
                    ),
                )
            }
        } else {
            emptyList()
        }
    }

    /**
     * The compile of [revision], this query's sources, which its code action requests and renames share: the cache's,
     * unless no request of the revision made it, and then made here, from the latest earlier revision's compile if one
     * is kept. [made] gets the module compiles that made it. A request cancelled or replaced meanwhile keeps only the
     * modules it finished, which the revision's next compile takes: a module compile that stopped short throws at
     * checkCurrent() before it is kept.
     */
    private fun revisionBase(
        revision: String,
        made: (Int) -> Unit = {},
    ): XdkCodeActionCache.Base? =
        actionCache.base(revision) { since ->
            val start = compiles
            try {
                build(texts, Proof.REPAIR, since = since, progress = revision)?.also { checkCurrent() }
            } finally {
                made(compiles - start)
            }
        }

    /**
     * A code action's proof compile of [proposed], which the requests of one [revision] share: editors ask on every
     * cursor move, and a quick fix's request and the intention list's prove the same candidate. A request cancelled or
     * replaced meanwhile keeps nothing, as its compile may have stopped short; checkCurrent() throws before it is kept.
     * It compiles only the modules that [proposed] changes and those that depend on them, with the revision's compile of
     * the others.
     */
    private fun shared(
        revision: String,
        proposed: Map<String, String>,
        proof: Proof = Proof.COMPLETE,
    ): CompilerRenameFacts? =
        actionCache.compiled(revision, proof to proposed) {
            compile(proposed, proof, reuse = actionCache.base(revision)).also { checkCurrent() }
        }

    private fun autoImports(
        uri: String,
        source: String,
        text: String,
        range: Range,
        before: CompilerRenameFacts,
        revision: String,
        resolved: (SemanticModel.Range) -> List<Diagnostic>,
    ): List<CodeAction> {
        val models = before.models.filter { it.sourceName == source }
        val start = SemanticModel.Position(range.start.line, range.start.column)
        val end = SemanticModel.Position(range.end.line, range.end.column)
        val unresolved =
            models
                .flatMap { it.occurrences }
                .filter { it.symbol == null && it.range.start <= end && it.range.end >= start }
        val names = unresolved.map { it.name }.distinct()
        val owner =
            project.modules.values.singleOrNull { it.uri == project.scope(uri) }
                ?: return emptyList()
        val packages = before.within(setOf(owner.uri)).packageImports
        val actions =
            names
                .flatMap { XdkAutoImports.targets(it, before, replacedImports()) }
                .distinct()
                .take(32)
                .mapNotNull { target ->
                    checkCurrent()
                    val graph = importGraph(owner, target) ?: return@mapNotNull null
                    val edit =
                        XdkAutoImports.edit(text, owner.name, target, packages) ?: return@mapNotNull null
                    val plan = XdkRename.Plan(texts, mapOf(source to listOf(edit)))
                    val after =
                        (if (graph === project) shared(revision, plan.proposed) else compile(plan.proposed, graph = graph))
                            ?: return@mapNotNull null
                    if (!XdkRename.preservesKnownBindings(before, after, plan)) {
                        return@mapNotNull null
                    }
                    CodeAction(
                        "Import '${target.path}' from ${target.module}",
                        CodeActionKind.QUICKFIX,
                        diagnostics =
                            unresolved
                                .filter { it.name == target.name }
                                .flatMap { resolved(it.range) }
                                .distinct(),
                        edit =
                            WorkspaceEdit(mapOf(uri to plan.textEdits(source)), versioned = true),
                    )
                }
        return if (isCurrent()) actions else emptyList()
    }

    /** A completion and its imports are one proof; never publish an import for an unfitted name. */
    fun importCompletions(
        uri: String,
        expectedText: String,
        prefix: PartialSemanticModel.MemberPrefix,
        visible: Set<String>,
    ): List<CompletionItem> {
        val source = XdkSources.file(uri)?.path ?: return emptyList()
        val text = texts[source]?.takeIf { it == expectedText } ?: return emptyList()
        val start = XdkRename.offset(text, prefix.range.start) ?: return emptyList()
        val end = XdkRename.offset(text, prefix.range.end) ?: return emptyList()
        val written = text.substring(start, end)
        if (!written.startsWith(prefix.text) || !XdkRename.identifier(written)) return emptyList()
        val owner = project.modules.values.singleOrNull { it.uri == project.scope(uri) } ?: return emptyList()
        // A name typed as a statement of its own, before the rest of the statement, leaves code that no completion of
        // it makes compile. The proof is then the code without the name: it compiles, and it compiles with the same
        // bindings once the import is added. Nothing in scope at the name declares the target's name, or the cursor
        // would complete it, so there the name is the import's.
        // Each proof starts from the revision's compile, which code actions and renames share: it compiles the owner's
        // module and the modules that depend on it, with the revision's compile of the others, which its edit leaves as
        // they are.
        val revisionCompile = revisionBase(revision())
        val vacated = texts + (source to text.removeRange(start, end))
        val base = if (XdkAutoImports.parses(vacated.getValue(source))) compile(vacated, reuse = revisionCompile) else null
        val before = base ?: revisionCompile?.facts ?: compile(texts, Proof.REPAIR) ?: return emptyList()
        val packages = before.within(setOf(owner.uri)).packageImports
        val items =
            XdkAutoImports
                .matchingTargets(prefix.text, before)
                .filter { it.name !in visible }
                .take(8)
                .mapNotNull { target ->
                    checkCurrent()
                    val graph = importGraph(owner, target) ?: return@mapNotNull null
                    val imported =
                        XdkAutoImports.edit((if (base == null) texts else vacated).getValue(source), owner.name, target, packages)
                            ?: return@mapNotNull null
                    // LSP requires additional edits to be disjoint from the replacement edit; an import made in the code
                    // without the name is at the same offset in the code with it only when it comes before the name.
                    val disjoint = imported.start < start || (base == null && imported.start > end)
                    if (!disjoint) return@mapNotNull null
                    val replacement = XdkRename.Edit(start, end, target.name)
                    val plan = XdkRename.Plan(texts, mapOf(source to listOf(replacement, imported)))
                    val proof = if (base == null) plan else XdkRename.Plan(vacated, mapOf(source to listOf(imported)))
                    val after = compile(proof.proposed, graph = graph, reuse = revisionCompile) ?: return@mapNotNull null
                    if (!XdkRename.preservesKnownBindings(before, after, proof)) return@mapNotNull null
                    val edits = plan.textEdits(source)
                    CompletionItem(
                        target.name,
                        CompletionItem.CompletionKind.CLASS,
                        "${target.path} — import from ${target.module}",
                        target.name,
                        textEdit = edits.first(),
                        sortText = "7:${target.name}:${target.module}:${target.path}",
                        additionalTextEdits = edits.drop(1),
                    )
                }
        return if (isCurrent()) items else emptyList()
    }

    private fun importGraph(
        owner: XdkSourceModule,
        target: XdkAutoImports.Target,
    ): XdkProject? {
        val addedSource = target.module != owner.name && target.module in project.modules && target.module !in owner.dependencies
        if (!addedSource) return project
        if (!discoverImports) return null
        return try {
            XdkProject(
                project.modules.values.map {
                    if (it.name == owner.name) XdkSourceModule(it.name, it.uri, it.dependencies + target.module, it.resourceRoots) else it
                },
            )
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun propertyFamily(
        facts: CompilerRenameFacts,
        target: ProofIdentity,
    ): Set<ProofIdentity>? {
        val family = linkedSetOf(target)
        do {
            val previous = family.size
            facts.properties.chains
                .filter { chain -> chain.members.any(family::contains) }
                .forEach { chain ->
                    if (!chain.supported) return null
                    family += chain.members
                }
        } while (family.size != previous)
        if (!facts.properties.declarations.containsAll(family)) return null
        return family
    }

    private fun methodFamily(
        facts: CompilerRenameFacts,
        target: ProofIdentity,
    ): Set<ProofIdentity>? {
        val family = members(target).toMutableSet()
        do {
            val previousSize = family.size
            facts.methods.chains
                .filter { chain -> chain.members.flatMap(::members).any(family::contains) }
                .forEach { chain ->
                    if (!chain.supported) return null
                    family += chain.members.flatMap(::members)
                }
            // A written union call couples otherwise independent contracts: renaming only one
            // leg would remove that call from the union's common method set.
            (facts.constants.values + facts.callables.values)
                .filterIsInstance<ProofIdentity.Alternatives>()
                .map(::members)
                .filter { it.any(family::contains) }
                .forEach { family += it }
        } while (family.size != previousSize)
        // A binary/library contract or synthetic method cannot be edited from configured sources.
        if (!facts.methods.declarations.containsAll(family)) return null
        return family
    }

    private fun members(identity: ProofIdentity): Set<ProofIdentity> =
        when (identity) {
            is ProofIdentity.Alternatives -> identity.targets.flatMapTo(linkedSetOf(), ::members)

            is ProofIdentity.Composed -> identity.members.flatMapTo(linkedSetOf(), ::members)

            is ProofIdentity.Parameter -> {
                members(identity.method).mapTo(linkedSetOf()) {
                    ProofIdentity.Parameter(it, identity.index)
                }
            }

            else -> setOf(identity)
        }

    /** Parameter names belong to callable slots, including differently named overrides. */
    private fun parameterFamily(
        facts: CompilerRenameFacts,
        target: ProofIdentity.Parameter,
    ): Set<ProofIdentity>? {
        val declarations =
            facts.models
                .flatMap { it.symbols }
                .filter {
                    it.declaration != null && it.declarationSource in texts
                }.mapNotNull { symbol -> facts.constants[symbol.id]?.let { it to symbol } }
                .toMap()
        val method = declarations[target.method]
        val methods =
            if (
                method != null &&
                (
                    method.name == "construct" ||
                        SemanticModel.Modifier.STATIC in method.modifiers
                )
            ) {
                setOf(target.method)
            } else {
                methodFamily(facts, target.method) ?: return null
            }
        // InvocationExpression.testFunction rejects named arguments on function values. Escaping
        // a selected method does not export parameter spellings; direct named calls and method
        // value bindings are still checked by the complete before/after graph proof.
        val parameters = methods.mapTo(linkedSetOf()) { ProofIdentity.Parameter(it, target.index) }
        return parameters.takeIf { declarations.keys.containsAll(it) }
    }

    /** Whether a proposed edit must preserve a complete compilation or repair an already incomplete one. */
    private enum class Proof {
        COMPLETE,
        REPAIR,
    }

    /**
     * Test hook: the compile of this query's sources that code actions share ([revisionBase]), from [since], an earlier
     * revision's, as the next revision's compile starts from it, or from nothing; not cached. The member-use tracker's
     * tests compare the two.
     */
    internal fun revisionCompile(since: XdkCodeActionCache.Base? = null): XdkCodeActionCache.Base? =
        build(texts, Proof.REPAIR, since = since)

    /** Test hook: a proof's compile of [proposed] from [reuse], the revision's, as code actions and renames compile. */
    internal fun proofCompile(
        proposed: Map<String, String>,
        reuse: XdkCodeActionCache.Base,
    ): XdkCodeActionCache.Base? = build(proposed, Proof.COMPLETE, reuse = reuse)

    /** Test hook: the text of this query's sources, by path, from which a test makes a proof's proposed sources. */
    internal fun sourceTexts(): Map<String, String> = texts

    private fun compile(
        text: Map<String, String>,
        proof: Proof = Proof.COMPLETE,
        moves: Map<String, String> = emptyMap(),
        graph: XdkProject = project,
        resourceMoves: XdkResourceMoves? = null,
        resourceSnapshots: Map<XdkSourceModule, XdkResources> = emptyMap(),
        failed: (List<ErrorListener.ErrorInfo>) -> Unit = {},
        reuse: XdkCodeActionCache.Base? = null,
    ): CompilerRenameFacts? = build(text, proof, moves, graph, resourceMoves, resourceSnapshots, failed, reuse)?.facts

    /**
     * The compile of [text], and what a proof, or the next revision's compile, needs of it to compile only some modules.
     * With [reuse], the revision's compile of this query's own sources, it compiles only the modules whose sources [text]
     * changes and the modules that depend on them: the others have the inputs they had, so they keep their facts and
     * artifacts, and a module that did not compile then does not now. With [since], an earlier revision's compile, the
     * revision's own compile of its sources does the same for the modules whose sources changed since, unless it cannot
     * be sure of the rest ([changedSince]). Of the modules that depend on those it compiles, it compiles again only those
     * that use what changed in their artifacts ([XdkMemberUseTracker]); the others keep their compile. A move, another
     * graph or resources of their own compile it all. As [progress], a revision's compile of its sources, it takes each
     * module that a stopped compile of the revision finished, and keeps each that it finishes for the next.
     */
    private fun build(
        text: Map<String, String>,
        proof: Proof = Proof.COMPLETE,
        moves: Map<String, String> = emptyMap(),
        graph: XdkProject = project,
        resourceMoves: XdkResourceMoves? = null,
        resourceSnapshots: Map<XdkSourceModule, XdkResources> = emptyMap(),
        failed: (List<ErrorListener.ErrorInfo>) -> Unit = {},
        reuse: XdkCodeActionCache.Base? = null,
        since: XdkCodeActionCache.Base? = null,
        progress: String? = null,
    ): XdkCodeActionCache.Base? {
        checkCurrent()
        if (proof == Proof.COMPLETE && sources.size != graph.modules.size) return null
        val artifacts = dependencies.modules.filterKeys { it !in project.modules }.toMutableMap()
        val missingDestinations = mutableMapOf<String, Map<SemanticModel.SourceLocation, XdkMissingMethods.Destination>>()
        val reported = mutableMapOf<String, List<String>>()
        val inputs = sources.entries.associate { (module, source) -> module.name to source.inputs }
        val revisions = dependencies.modules.mapValues { it.value.revision }
        val plain = moves.isEmpty() && graph === project && resourceMoves == null && resourceSnapshots.isEmpty()
        val prior = if (reuse != null) reuse.takeIf { plain } else since?.takeIf { plain && proof == Proof.REPAIR && text === texts }
        // the modules whose own sources changed, by root URI
        val changed =
            when {
                prior == null -> null

                prior === reuse ->
                    (text.keys + texts.keys)
                        .filter { path -> text[path] != texts[path] }
                        .mapNotNullTo(hashSetOf()) { path -> project.scope(File(path)) }

                else -> changedSince(prior, inputs, revisions)
            }
        val edited = changed?.flatMapTo(hashSetOf(), project::affected)
        // as a module's compile rejects a source that no module of the graph holds
        if (edited != null && text.keys.any { graph.scope(it) == null }) return null
        // which of the modules that depend on those compiled again keep their compile, and why
        val tracker = prior?.let(::XdkMemberUseTracker)
        val decisions = linkedMapOf<String, XdkMemberUseTracker.Decision>()

        // A module whose own sources are unchanged keeps its compile when it uses none of what changed in the artifacts
        // of the modules it depends on that compiled again (XdkMemberUseTracker).
        fun keeps(module: XdkSourceModule): Boolean {
            if (tracker == null || changed == null || module.uri in changed) return false
            val upstream = graph.buildOrder(module.uri).filter { it.uri != module.uri }.mapTo(hashSetOf()) { it.name }
            val texts =
                sources[module]
                    ?.inputs
                    ?.text
                    ?.values
                    .orEmpty()
            return tracker.decide(module, upstream, texts, artifacts).also { decisions[module.name] = it }.keeps
        }

        // A module of the revision's compile that finished, kept for the revision's next compile, should this one stop.
        fun finish(
            module: XdkSourceModule,
            finished: XdkCodeActionCache.Finished,
        ) {
            checkCurrent()
            progress?.let { actionCache.finish(it, module.name, finished) }
        }

        val attempts =
            graph
                .buildOrder()
                .mapNotNull { module ->
                    if (prior != null && edited != null && (module.uri !in edited || keeps(module))) {
                        checkCurrent()
                        val artifact = prior.artifacts[module.name]
                        if (artifact == null && proof == Proof.COMPLETE) return null
                        artifact?.let { artifacts[module.name] = it }
                        prior.destinations[module.name]?.let { missingDestinations[module.name] = it }
                        prior.errors[module.name]?.let { reported[module.name] = it }
                        return@mapNotNull prior.facts.module(module.uri)?.let { module.uri to it }
                    }
                    // a module compiled again tells the tracker its artifact once it has one; until then, and for good if it
                    // does not compile or cannot, that it has none
                    tracker?.compiled(module.name, null)
                    val source =
                        sources.entries
                            .firstOrNull {
                                (moves[it.key.root.path] ?: it.key.root.path) == module.root.path
                            }?.value ?: return@mapNotNull null
                    checkCurrent()
                    if (
                        module.dependencies.any {
                            it !in artifacts && it !in XdkLibraries.moduleNames
                        }
                    ) {
                        if (proof != Proof.COMPLETE) return@mapNotNull null
                        return null
                    }
                    progress?.let { actionCache.finished(it, module.name) }?.let { done ->
                        done.artifact?.let { artifacts[module.name] = it }
                        tracker?.compiled(module.name, done.artifact)
                        done.destinations?.let { missingDestinations[module.name] = it }
                        done.errors?.let { reported[module.name] = it }
                        return@mapNotNull done.facts?.let { module.uri to it }
                    }
                    // An earlier independent root is not a dependency. Reopening all prior
                    // artifacts
                    // both admits undeclared source imports and retains quadratic compiler state.
                    // Host binaries remain available, including their transitive binary
                    // dependencies.
                    val sourceDependencies =
                        graph.buildOrder(module.uri).mapTo(hashSetOf()) { it.name }
                    val inputs =
                        artifacts.filterKeys {
                            it !in graph.modules || it in sourceDependencies
                        }
                    val destinations =
                        missingDestinations
                            .filterKeys(sourceDependencies::contains)
                            .values
                            .flatMap { it.entries }
                            .associate { it.toPair() }
                    val open = XdkDependencies(inputs.values.toList()).open()
                    val heard = ErrorList()
                    val errors = ErrorListener.cancellable(heard, cancelled)
                    val originalRoot =
                        sources.entries
                            .single { it.value === source }
                            .key.root
                    // Reassign captured source members to their proposed module, never to a
                    // guessed filesystem owner. Each module still uses its own resource policy.
                    if (text.keys.any { graph.scope(it) == null }) {
                        return null
                    }
                    val compilation =
                        try {
                            compileTree(
                                XdkSources.replay(
                                    originalRoot,
                                    resourceSnapshots.entries.firstOrNull { it.key.root == originalRoot }?.value?.let {
                                        source.inputs.copy(resources = it)
                                    } ?: source.inputs,
                                    text,
                                    moves,
                                    resourceMoves,
                                    if (moves.isEmpty()) listOf(source.inputs) else sources.values.map { it.inputs },
                                ),
                                open.repository,
                                errors,
                            )
                        } catch (_: XdkResourceMoves.UnprovenResource) {
                            return null
                        }
                    checkCurrent()
                    if (
                        !compilation.succeeded() ||
                        heard.hasSeriousErrors() ||
                        compilation.file()?.module?.name != module.name
                    ) {
                        if (proof == Proof.REPAIR) {
                            val partial = compilation.renameFacts(open, includeMissingMethods = true, missingDestinations = destinations)
                            val fresh = XdkDependencies(inputs.values.toList()).open()
                            val declarationErrors =
                                ErrorListener.cancellable(ErrorList(), cancelled)
                            val declarations =
                                ExecutionTrace
                                    .api(
                                        "EmbeddingSupport.analyzeDeclarations(tree)",
                                        module.uri,
                                    ) {
                                        EmbeddingSupport
                                            .instance()
                                            .analyzeDeclarations(
                                                XdkSources.replay(
                                                    originalRoot,
                                                    source.inputs,
                                                    text,
                                                    moves,
                                                ),
                                                fresh.repository,
                                                declarationErrors,
                                            )
                                    }.orElse(null)
                            checkCurrent()
                            val headers =
                                declarations?.memberActionFacts(
                                    fresh,
                                    declarationErrors,
                                    partial.missingMethodInputs,
                                    destinations,
                                )
                            val repaired =
                                if (
                                    headers != null &&
                                    !declarationErrors.hasSeriousErrors() &&
                                    !declarationErrors.isAbortDesired
                                ) {
                                    CompilerRenameFacts.merge(
                                        mapOf("headers" to headers, "partial" to partial),
                                    )
                                } else {
                                    partial
                                }
                            reported[module.name] = described(heard.errors)
                            finish(module, XdkCodeActionCache.Finished(repaired, errors = reported[module.name]))
                            return@mapNotNull module.uri to repaired
                        }
                        failed(heard.errors)
                        return null
                    }
                    val facts =
                        compilation.projectRenameFacts(
                            open,
                            errors,
                            includeMembers = proof == Proof.REPAIR,
                        )
                    reported[module.name] = described(heard.errors)
                    if (heard.hasSeriousErrors() || errors.isAbortDesired) {
                        checkCurrent()
                        if (proof != Proof.COMPLETE) {
                            finish(module, XdkCodeActionCache.Finished(errors = reported[module.name]))
                            return@mapNotNull null
                        }
                        failed(heard.errors)
                        return null
                    }
                    val artifact = compilation.toDependency()
                    artifacts[module.name] = artifact
                    tracker?.compiled(module.name, artifact)
                    if (proof == Proof.REPAIR) {
                        missingDestinations[module.name] =
                            compilation.missingMethodDestinations(module.dependencies + XdkLibraries.moduleNames)
                    }
                    finish(module, XdkCodeActionCache.Finished(facts, artifact, missingDestinations[module.name], reported[module.name]))
                    module.uri to facts
                }.toMap()
        checkCurrent()
        if (decisions.isNotEmpty()) {
            val (kept, compiled) = decisions.entries.partition { it.value.keeps }
            logger.info(
                "compile: of the {} modules that depend on those compiled again, {} keep their compile{} and {} compile again{}",
                decisions.size,
                kept.size,
                if (kept.isEmpty()) "" else " (${kept.joinToString { it.key }})",
                compiled.size,
                if (compiled.isEmpty()) "" else " (${compiled.joinToString("; ") { "${it.key}: ${it.value.reason}" }})",
            )
        }
        return XdkCodeActionCache.Base(
            CompilerRenameFacts.merge(attempts),
            artifacts.filterKeys(project.modules::containsKey),
            missingDestinations,
            reported,
            inputs,
            project,
            revisions,
        )
    }

    /**
     * The modules whose sources, as [inputs] has them by module name, changed since [since], an earlier revision's
     * compile, by root URI: a revision's compile that starts from it compiles them, and the modules that depend on
     * them. Null when it may not start from it, and compiles every module: the graph or its modules changed, or the
     * binary dependencies' [revisions], or a module upstream of a changed one did not compile then.
     */
    private fun changedSince(
        since: XdkCodeActionCache.Base,
        inputs: Map<String, XdkSources.Inputs>,
        revisions: Map<String, String>,
    ): Set<String>? {
        if (since.project?.sameConfiguration(project) != true || since.dependencies != revisions) return null
        if (inputs.keys != project.modules.keys || since.inputs.keys != inputs.keys) return null
        val changed = project.buildOrder().filter { since.inputs[it.name]?.unaliased() != inputs[it.name]?.unaliased() }
        if (changed.any { module -> project.buildOrder(module.uri).any { it.name != module.name && it.name !in since.artifacts } }) {
            return null
        }
        return changed.mapTo(hashSetOf()) { it.uri }
    }

    /** What a module's compile reported, each error as a line that two compiles of the same give alike. */
    private fun described(errors: List<ErrorListener.ErrorInfo>): List<String> =
        errors.map {
            "${it.severity} ${it.code} ${it.source?.fileName}:${it.line}:${it.offset}-${it.endLine}:${it.endOffset} ${it.messageText}"
        }

    private fun checkCurrent() {
        if (cancelled()) throw CancellationException()
    }

    /**
     * Reject changed closed sources/membership even when their watcher notification is delayed: the sources as they
     * are now, the editors' documents ([liveOverlays]) and the files of the rest, have the text that the query captured,
     * whichever of them an editor has open. A document that was open as the query started and closed since with its
     * file's text is read of its file, whose later change the query's own overlays would hide.
     */
    private fun isCurrent(): Boolean {
        checkCurrent()
        val buffers = liveOverlays()
        return try {
            captured
                .all { (module, original) ->
                    val current =
                        try {
                            XdkSources
                                .capture(
                                    module.root,
                                    buffers,
                                    module.resourceFiles,
                                    cancelled,
                                ).inputs
                        } catch (_: IOException) {
                            null
                        }
                    // which of the files an editor has open, as its URI, is no input of the answer
                    current?.copy(aliases = emptyMap()) == original.getOrNull()?.inputs?.copy(aliases = emptyMap())
                }.also { checkCurrent() }
        } catch (_: IOException) {
            false
        }
    }

    private fun SemanticModel.Symbol.location(): SemanticModel.SourceLocation? =
        declaration?.let { range ->
            declarationSource?.let { SemanticModel.SourceLocation(it, range) }
        }

    /**
     * The import targets of the libraries that the workspace's own modules replace, from the artifacts of their last
     * successful compiles; only a workspace module compiled from source may have a library's name.
     */
    private fun replacedImports(): Map<String, List<XdkAutoImports.Target>> =
        navigationIndex
            .snapshot()
            .builds.values
            .mapNotNull { it.artifact }
            .filter { it.fromSource && it.module in XdkLibraries.moduleNames }
            .associate { it.module to it.imports }
}

private val logger = LoggerFactory.getLogger(XdkProjectQueries::class.java)

/** Why `textDocument/rename` refuses a rename that also changes the configured source modules. */
private const val SOURCE_MODULES_RENAME =
    "This rename also changes the configured source modules (xtc.compiler.sourceModules), which " +
        "textDocument/rename can't update; rename it in a client that sends xtc/rename, " +
        "such as the Ecstasy plugins for IntelliJ and VS Code"

/**
 * Why a rename, or another [operation], as a move, can't be proven while [modules] do not compile: its proof compiles them
 * before and after the edit.
 */
internal fun uncompiledRename(
    modules: List<String>,
    operation: String = "rename",
): String =
    "This $operation can't be proven while ${inWords(modules)} ${if (modules.size == 1) "does" else "do"} not compile: " +
        "fix the errors, then $operation again"

/** Why a rename can't be proven while [module] has not compiled yet, as while it compiles after an edit. */
internal fun notYetCompiledRename(module: String): String =
    "This rename can't be proven until $module has compiled: rename again once it has"

/** Why a rename, or another [operation], as a move, can't be proven while the sources of [modules] can't be read. */
internal fun unreadRename(
    modules: List<String>,
    operation: String = "rename",
): String = "This $operation can't be proven while the sources of ${inWords(modules)} can't be read"

/** Why a rename can't be proven while discovery of the workspace's source modules has [problem]. */
internal fun discoveryRename(problem: String): String =
    "This rename can't be proven while the workspace's source modules have a problem: $problem"

/** [names] as a sentence names them: `A`, `A and B`, `A, B and C`. */
private fun inWords(names: List<String>): String =
    if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString() + " and " + names.last()

/**
 * A note on the root of a workspace module that replaces a bundled library and has errors: the server compiles it with
 * the compiler that it was built with, so a repository whose compiler is newer can fail here for that alone.
 */
private fun replacedLibraryNote(
    module: XdkSourceModule,
    diagnostics: List<Diagnostic>,
): List<Diagnostic> =
    if (XdkLibraryReplacement.replaces(module.name) && diagnostics.any { it.severity == Diagnostic.Severity.ERROR }) {
        listOf(
            Diagnostic(
                location = Location(module.uri, 0, 0, 0, 0),
                severity = Diagnostic.Severity.INFORMATION,
                message =
                    "The language server compiles ${module.name}, which replaces the bundled library, with the " +
                        "compiler it was built with. If this repository's compiler is newer, these errors may come from " +
                        "that; an editor plugin built from this repository compiles with the same compiler.",
                code = Diagnostic.Codes.REPLACED_LIBRARY,
                source = Diagnostic.SOURCE,
            ),
        )
    } else {
        emptyList()
    }

/** [bytes] in megabytes, as `1850 MB`. */
internal fun megabytes(bytes: Long): String = "${bytes shr 20} MB"

/** The heap in use now, garbage not yet collected included. */
internal fun heapInUse(): Long = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
