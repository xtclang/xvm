package org.xvm.lsp.adapter.xdk

import org.xvm.lsp.adapter.CallHierarchyIncomingCall
import org.xvm.lsp.adapter.CallHierarchyItem
import org.xvm.lsp.adapter.CallHierarchyOutgoingCall
import org.xvm.lsp.adapter.CodeLens
import org.xvm.lsp.adapter.CodeLensCommand
import org.xvm.lsp.adapter.Position
import org.xvm.lsp.adapter.Range
import org.xvm.lsp.adapter.TypeHierarchyItem
import org.xvm.lsp.model.Location
import org.xvm.lsp.model.SymbolInfo

/**
 * What a question about the workspace found in the modules that compiled, and the names of the modules that it could not
 * ask ([unasked]): each does not compile, or imports one that does not.
 */
internal data class Found<T>(
    val items: List<T>,
    val unasked: List<String> = emptyList(),
)

/**
 * Detached graph views. Hierarchy handles are bound to the exact source/configuration digest. [missing] holds the modules
 * that did not compile, and [closed] the sources of the modules that compiled with every module that depends on them.
 */
internal class XdkWorkspaceNavigation(
    private val views: Map<String, SemanticModel>,
    private val revision: String,
    val missing: Set<String>,
    private val closed: Set<String>,
    private val dependencySources: Map<String, String>,
) {
    // the views share their facts, of the whole graph
    private val model = views.values.firstOrNull()
    private val hierarchy = XdkHierarchy(views)
    private val calls = XdkCalls(views)
    private val sourceUris =
        views.keys.mapNotNull { uri -> XdkSources.file(uri)?.let { it to uri } }.toMap()

    private fun sourceUri(uri: String): String = if (uri in views) uri else sourceUris[XdkSources.file(uri)] ?: uri

    /**
     * The workspace's types, methods, properties, modules and packages that [query] asks for, as [SymbolQuery] matches a
     * name or a qualified name: a declaration is in its module and the packages, types, properties and methods that its
     * identity names ([SemanticModel.Symbol.place]); a module, or a declaration without an identity, is in the types
     * whose declarations span its name.
     */
    fun symbols(query: String): List<SymbolInfo> {
        val asked = SymbolQuery(query)
        return views
            .flatMap { (uri, model) ->
                val types =
                    model.typeDeclarations.values
                        .filter { it.location.sourceName == model.sourceName }
                        .sortedBy { it.location.range.start }
                val names = model.symbols.associate { it.id to it.name }

                // the module and the packages, types, properties and methods that the symbol is in, as its identity has
                // them; for a module, or one without an identity, the types whose declarations span its name, outermost first
                fun within(symbol: SemanticModel.Symbol): Pair<String?, List<String>> {
                    symbol.place?.let { return it.module to it.containers }
                    val at = requireNotNull(symbol.declaration).start
                    return null to types.filter { it.symbol != symbol.id && at in it.location.range }.mapNotNull { names[it.symbol] }
                }
                model.symbols
                    .filter { symbol ->
                        symbol.declarationSource == model.sourceName &&
                            symbol.declaration != null &&
                            symbol.kind in
                            setOf(
                                SemanticModel.SymbolKind.TYPE,
                                SemanticModel.SymbolKind.METHOD,
                                SemanticModel.SymbolKind.PROPERTY,
                                SemanticModel.SymbolKind.MODULE,
                                SemanticModel.SymbolKind.PACKAGE,
                            ) &&
                            (
                                query.isBlank() ||
                                    asked.matches(symbol.name) { within(symbol).let { (module, path) -> listOfNotNull(module) + path } }
                            )
                    }.map { symbol ->
                        val range = requireNotNull(symbol.declaration)
                        val (module, path) = within(symbol)
                        SymbolInfo.of(
                            symbol.name,
                            when (symbol.kind) {
                                SemanticModel.SymbolKind.METHOD -> SymbolInfo.SymbolKind.METHOD
                                SemanticModel.SymbolKind.PROPERTY -> SymbolInfo.SymbolKind.PROPERTY
                                SemanticModel.SymbolKind.MODULE -> SymbolInfo.SymbolKind.MODULE
                                SemanticModel.SymbolKind.PACKAGE -> SymbolInfo.SymbolKind.PACKAGE
                                else -> SymbolInfo.SymbolKind.CLASS
                            },
                            Location(
                                uri,
                                range.start.line,
                                range.start.column,
                                range.end.line,
                                range.end.column,
                            ),
                            module,
                            path,
                        )
                    }
            }.distinctBy { it.location }
            .sortedBy { it.name }
    }

    /**
     * A reference list promises closure: it lists the uses only when every module that can use the declaration compiled
     * ([whole]), so a module that fails elsewhere in the graph leaves it as it is.
     */
    fun references(
        uri: String,
        line: Int,
        column: Int,
        includeDeclaration: Boolean,
    ): List<Location> {
        val target = views[sourceUri(uri)]?.referencedAt(line, column) ?: return emptyList()
        if (!whole(target)) return emptyList()
        return occurrences(setOf(target), includeDeclaration)
    }

    /**
     * The workspace's uses of what a library's source declares at [declaration]; none unless every module compiled, as any
     * module can use it ([whole]).
     */
    fun libraryReferences(declaration: Location): List<Location> =
        occurrences(librarySymbols(declaration).map { it.id }.filterTo(hashSetOf(), ::whole), includeDeclaration = false)

    /**
     * The uses of the declaration whose name is at this position, in every module that compiled, whether or not one that
     * did not may have more, which [references] and [libraryReferences] would answer with none.
     */
    fun uses(
        uri: String,
        line: Int,
        column: Int,
    ): List<Location> {
        val targets =
            views[sourceUri(uri)]?.referencedAt(line, column)?.let(::setOf)
                ?: librarySymbols(Location(uri, line, column, line, column)).mapTo(hashSetOf()) { it.id }
        return occurrences(targets, includeDeclaration = false)
    }

    private fun occurrences(
        symbols: Set<SemanticModel.SymbolId>,
        includeDeclaration: Boolean,
    ): List<Location> =
        views
            .flatMap { (source, model) ->
                (model.occurrences + model.importNames)
                    .filter {
                        it.symbol in symbols &&
                            (includeDeclaration || it.role != SemanticModel.Role.DECLARATION)
                    }.map {
                        Location(
                            source,
                            it.range.start.line,
                            it.range.start.column,
                            it.range.end.line,
                            it.range.end.column,
                        )
                    }
            }.distinct()
            .sortedWith(compareBy(Location::uri, Location::startLine, Location::startColumn))

    /**
     * Whether this index holds every use of [symbol]: its declaring module and the modules that depend on that one, the
     * only ones that can use it, compiled. A declaration that no source here holds, as the XDK's, any module can use.
     */
    private fun whole(symbol: SemanticModel.SymbolId): Boolean {
        val declaring =
            views
                .filterValues { model -> model.occurrences.any { it.symbol == symbol && it.role == SemanticModel.Role.DECLARATION } }
                .keys
        return if (declaring.isEmpty()) missing.isEmpty() else closed.containsAll(declaring)
    }

    /** One pass over the uses, imports' too, not one full reference search per declaration; the file's when its uses are [whole]. */
    fun referenceLenses(uri: String): List<CodeLens> {
        if (sourceUri(uri) !in closed) return emptyList()
        val model = views[sourceUri(uri)] ?: return emptyList()
        val references =
            views
                .flatMap { (source, view) ->
                    (view.occurrences + view.importNames)
                        .filter { it.role != SemanticModel.Role.DECLARATION && it.symbol != null }
                        .map { occurrence ->
                            occurrence.symbol to
                                Location(
                                    source,
                                    occurrence.range.start.line,
                                    occurrence.range.start.column,
                                    occurrence.range.end.line,
                                    occurrence.range.end.column,
                                )
                        }
                }.groupBy({ it.first }, { it.second })
        return model.symbols
            .filter {
                it.headerStart != null && it.declarationSource == model.sourceName &&
                    it.kind in setOf(SemanticModel.SymbolKind.TYPE, SemanticModel.SymbolKind.METHOD, SemanticModel.SymbolKind.PROPERTY) &&
                    !isFinalizer(it)
            }.mapNotNull { symbol ->
                val range = symbol.declaration ?: return@mapNotNull null
                val locations =
                    references[symbol.id]
                        .orEmpty()
                        .distinct()
                        .sortedWith(compareBy(Location::uri, Location::startLine, Location::startColumn))

                fun position(
                    line: Int,
                    column: Int,
                ) = mapOf("line" to line, "character" to column)
                CodeLens(
                    Range(Position(range.start.line, range.start.column), Position(range.end.line, range.end.column)),
                    CodeLensCommand(
                        "${locations.size} ${if (locations.size == 1) "reference" else "references"}",
                        "xtc.showReferences",
                        listOf(
                            uri,
                            position(range.start.line, range.start.column),
                            locations.map { location ->
                                mapOf(
                                    "uri" to location.uri,
                                    "range" to
                                        mapOf(
                                            "start" to position(location.startLine, location.startColumn),
                                            "end" to position(location.endLine, location.endColumn),
                                        ),
                                )
                            },
                        ),
                    ),
                )
            }.distinctBy { it.range }
            .sortedWith(compareBy({ it.range.start.line }, { it.range.start.column }))
    }

    /**
     * Whether [symbol] is a constructor's `finally` block, which the compiler makes a method of that name: part of the
     * constructor, which nothing refers to on its own, and a keyword that no declared method can be named.
     */
    private fun isFinalizer(symbol: SemanticModel.Symbol): Boolean =
        symbol.kind == SemanticModel.SymbolKind.METHOD && symbol.name == "finally"

    fun definition(
        uri: String,
        line: Int,
        column: Int,
    ): Location? =
        views[sourceUri(uri)]?.definitionLocationAt(line, column)?.let {
            locations(listOf(it)).singleOrNull()
        }

    fun typeDefinitions(
        uri: String,
        line: Int,
        column: Int,
    ): List<Location> = locations(views[sourceUri(uri)]?.typeDefinitionLocationsAt(line, column).orEmpty())

    fun declarations(
        uri: String,
        line: Int,
        column: Int,
    ): List<Location> = locations(views[sourceUri(uri)]?.declarationLocationsAt(line, column).orEmpty())

    fun implementations(
        uri: String,
        line: Int,
        column: Int,
    ): List<Location> = locations(views[sourceUri(uri)]?.implementationLocationsAt(line, column).orEmpty())

    /** What implements [declaration], the place of a name that a library's source declares, in the workspace's modules. */
    fun libraryImplementations(declaration: Location): List<Location> =
        locations(model?.implementationLocations(librarySymbols(declaration).map { it.id }).orEmpty())

    /** The type that a library's source declares at [declaration], as an item whose subtypes [librarySubtypes] gives. */
    fun libraryTypes(declaration: Location): List<TypeHierarchyItem> =
        librarySymbols(declaration).filter { it.kind == SemanticModel.SymbolKind.TYPE }.take(1).mapNotNull { symbol ->
            hierarchy.libraryItem(symbol, declaration.uri)?.copy(data = revision)
        }

    /** The workspace's types that extend or implement the type that a library's source declares at [declaration]. */
    fun librarySubtypes(declaration: Location): List<TypeHierarchyItem> =
        hierarchy.subtypes(librarySymbols(declaration).map { it.id }).map { it.copy(data = revision) }

    /** The method that a library's source declares at [declaration], as an item whose callers [libraryCallers] gives. */
    fun libraryCallables(declaration: Location): List<CallHierarchyItem> =
        librarySymbols(declaration).filter { it.kind == SemanticModel.SymbolKind.METHOD }.take(1).mapNotNull { symbol ->
            calls.libraryItem(symbol, declaration.uri)?.copy(data = revision)
        }

    /** The workspace's calls of the method that a library's source declares at [declaration]. */
    fun libraryCallers(declaration: Location): List<CallHierarchyIncomingCall> =
        bound(calls.incoming(librarySymbols(declaration).map { it.id }))

    /** [libraryCallers] of [item], one of [libraryCallables]: none once the graph is another than the one that gave it. */
    fun libraryCallers(
        item: CallHierarchyItem,
        declaration: Location,
    ): List<CallHierarchyIncomingCall> = if (item.data == revision) libraryCallers(declaration) else emptyList()

    /**
     * The graph's symbols of what a library's source declares under the name at [declaration]'s start: normally one, as the
     * graph joins its modules' symbols of a declaration, and none when no module names, extends or implements it.
     */
    private fun librarySymbols(declaration: Location): List<SemanticModel.Symbol> {
        val at = SemanticModel.Position(declaration.startLine, declaration.startColumn)
        val file = XdkSources.file(declaration.uri) ?: return emptyList()
        return model
            ?.symbols
            .orEmpty()
            .filter { symbol ->
                symbol.declaration?.contains(at) == true && symbol.declarationSource?.let(::librarySource)?.let(XdkSources::file) == file
            }
    }

    fun prepareTypes(
        uri: String,
        line: Int,
        column: Int,
    ): List<TypeHierarchyItem> = hierarchy.prepare(sourceUri(uri), line, column).map { it.copy(data = revision) }

    fun parents(item: TypeHierarchyItem): List<TypeHierarchyItem> =
        current(item)?.let(hierarchy::supertypes).orEmpty().map { it.copy(data = revision) }

    fun children(item: TypeHierarchyItem): List<TypeHierarchyItem> =
        current(item)?.let(hierarchy::subtypes).orEmpty().map { it.copy(data = revision) }

    fun prepareCalls(
        uri: String,
        line: Int,
        column: Int,
    ): List<CallHierarchyItem> = calls.prepare(sourceUri(uri), line, column).map { it.copy(data = revision) }

    fun incoming(item: CallHierarchyItem): List<CallHierarchyIncomingCall> = bound(current(item)?.let(calls::incoming).orEmpty())

    private fun bound(calls: List<CallHierarchyIncomingCall>): List<CallHierarchyIncomingCall> =
        calls.map { it.copy(from = it.from.copy(data = revision)) }

    fun outgoing(item: CallHierarchyItem): List<CallHierarchyOutgoingCall> =
        current(item)?.let(calls::outgoing).orEmpty().map {
            it.copy(to = it.to.copy(data = revision))
        }

    private fun current(item: TypeHierarchyItem): TypeHierarchyItem? =
        item
            .takeIf { it.data == revision }
            ?.let {
                hierarchy
                    .prepare(it.uri, it.selectionRange.start.line, it.selectionRange.start.column)
                    .singleOrNull { candidate ->
                        candidate.range == item.range &&
                            candidate.selectionRange == item.selectionRange
                    }
            }

    private fun current(item: CallHierarchyItem): CallHierarchyItem? =
        item
            .takeIf { it.data == revision }
            ?.let {
                calls
                    .prepare(it.uri, it.selectionRange.start.line, it.selectionRange.start.column)
                    .singleOrNull { candidate ->
                        candidate.range == item.range &&
                            candidate.selectionRange == item.selectionRange
                    }
            }

    /** The URI of the library source [name], a dependency's or a bundled library's, or null for any other. */
    private fun librarySource(name: String): String? = dependencySources[name] ?: XdkLibrarySources.sourceUri(name)

    private fun locations(locations: List<SemanticModel.SourceLocation>): List<Location> =
        locations
            .mapNotNull { target ->
                (
                    views.entries.firstOrNull { it.value.sourceName == target.sourceName }?.key
                        ?: target.sourceName?.let(::librarySource)
                )?.let { uri ->
                    val range =
                        Range(
                            Position(target.range.start.line, target.range.start.column),
                            Position(target.range.end.line, target.range.end.column),
                        )
                    Location(
                        uri,
                        range.start.line,
                        range.start.column,
                        range.end.line,
                        range.end.column,
                    )
                }
            }.distinct()
            .sortedWith(compareBy(Location::uri, Location::startLine, Location::startColumn))
}
