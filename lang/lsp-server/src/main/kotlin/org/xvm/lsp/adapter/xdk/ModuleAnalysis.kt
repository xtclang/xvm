package org.xvm.lsp.adapter.xdk

import org.xvm.lsp.adapter.CallHierarchyItem
import org.xvm.lsp.adapter.Position
import org.xvm.lsp.adapter.Range
import org.xvm.lsp.adapter.TypeHierarchyItem
import org.xvm.lsp.model.Diagnostic
import org.xvm.lsp.model.Location
import org.xvm.lsp.model.SymbolInfo
import java.net.URI

/** Installed atomically, so all member views always belong to the same compilation. */
internal data class ModuleAnalysis(
    val documents: Map<String, Analysis>,
    val diagnostics: List<Diagnostic>,
    val dependencies: Set<String>,
    val succeeded: Boolean,
    val dependencySources: Map<String, String>,
    val inputs: XdkDependencies,
    val artifact: XdkDependency? = null,
    /**
     * A copy of the documents' URIs, never the map's key set: that view holds the map, and so the documents, in
     * whatever keeps it, as the module build cache does.
     */
    val documentUris: Set<String> = documents.keys.toSet(),
    val sourceInputs: XdkSources.Inputs? = null,
    val sourceTexts: Map<String, String> = emptyMap(),
    /** The module's callable entry methods, found on the compiler worker. */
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
internal data class Analysis(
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
