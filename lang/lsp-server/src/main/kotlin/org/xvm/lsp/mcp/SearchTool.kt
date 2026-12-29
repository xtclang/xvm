package org.xvm.lsp.mcp

import org.eclipse.lsp4j.SymbolKind
import org.xvm.lsp.adapter.xdk.XdkLibrarySources
import org.xvm.lsp.server.QualifiedSymbol
import org.xvm.lsp.server.XtcLanguageServer

/**
 * `xtc_search`: the declarations of the workspace and its libraries whose names a query asks for, as Go to Symbol finds
 * them ([XtcLanguageServer.symbols]), each by the qualified name that the other tools take, with its kind and its
 * `path:line`. The workspace's come first, then the libraries', each closest first; a list cut at `limit` or at
 * [TEXT_LIMIT] says how to narrow it.
 */
internal fun searchTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_SEARCH, "Ecstasy symbol search", DESCRIPTION, SearchArguments) { call ->
        val query = call[query]
        val kinds = call[kind]
        val scope = call[scope]
        val limit = call[limit]
        val server = workspace.ready(call)
        server.checkCompiled()
        val symbols = server.symbols(query).answer()
        val found =
            symbols.items
                .filter { scope == Scope.ALL || it.library == (scope == Scope.LIBRARIES) }
                .filter { kinds == null || it.kind in kinds }
        val narrowed = listOfNotNull("`kind`".takeIf { kinds != null }, "`scope`".takeIf { scope != Scope.ALL }).joinToString(" and ")
        val left =
            (if (scope == Scope.LIBRARIES) "" else server.notSearched(symbols.unasked, roots)) +
                if (scope == Scope.WORKSPACE || query.length >= XdkLibrarySources.SYMBOL_QUERY) {
                    ""
                } else {
                    "The libraries are searched for ${XdkLibrarySources.SYMBOL_QUERY} letters or more.\n"
                }
        ToolResult.text(
            when {
                found.isNotEmpty() -> listing(query, found, left, limit, roots)

                symbols.items.isNotEmpty() ->
                    "No symbols for `$query` with this $narrowed: ${counted(symbols.items.size, "symbol")} left out.\n$left".trimEnd()

                else ->
                    "No symbols for `$query`.\n${left}A name finds the declarations whose names contain it, ignoring case; a " +
                        "qualified name, as `Map.get`, also those whose containers' names hold its first parts."
            },
        )
    }

/**
 * What was [found] for [query], at most [limit] of it, after a header that counts it and says what was [left] out of the
 * search.
 */
private fun listing(
    query: String,
    found: List<QualifiedSymbol>,
    left: String,
    limit: Int,
    roots: Roots,
): String {
    val libraries = found.count { it.library }
    val split = if (libraries in 1 until found.size) ": ${found.size - libraries} in the workspace, $libraries in libraries" else ""
    val header = "${counted(found.size, "symbol")} for `$query`$split.\n$left"
    val lines =
        found
            .take(limit)
            .asSequence()
            .map { "  ${it.qualifiedName}  ${kindName(it.kind)}  ${roots.shown(it.location)}\n" }
            .fitting(TEXT_LIMIT - header.length, length = String::length)
    val notice =
        when {
            lines.size == found.size -> ""

            else ->
                "Listed: ${lines.size} of ${found.size}, closest first. Narrow with `kind` or `scope`, or qualify the query" +
                    if (lines.size == limit && limit < LIMITS.last) ", or raise `limit`.\n" else ".\n"
        }
    return header + notice + lines.joinToString("")
}

/** The kind of a declaration, as the tools name it. */
internal fun kindName(kind: SymbolKind): String =
    when (kind) {
        SymbolKind.Constant -> "const"
        SymbolKind.TypeParameter -> "type parameter"
        else -> kind.name.lowercase()
    }

/** The kinds of the declarations of types: classes, interfaces, enums, consts and structs. */
internal val TYPE_KINDS = setOf(SymbolKind.Class, SymbolKind.Interface, SymbolKind.Enum, SymbolKind.Constant, SymbolKind.Struct)

/** The kinds of declaration that are methods, functions and constructors. */
internal val METHOD_KINDS = setOf(SymbolKind.Method, SymbolKind.Constructor, SymbolKind.Function)

/** The `kind` argument's values, by the kinds of declaration that each lists. */
private val KINDS =
    mapOf(
        "module" to setOf(SymbolKind.Module),
        "package" to setOf(SymbolKind.Package),
        "type" to TYPE_KINDS,
        "method" to METHOD_KINDS,
        "property" to setOf(SymbolKind.Property, SymbolKind.Field),
    )

/** How many declarations a search may be asked to list at most. */
private val LIMITS = 1..500

/** Whose declarations a search lists. */
private enum class Scope { WORKSPACE, LIBRARIES, ALL }

private const val DESCRIPTION =
    "Finds the declarations of the workspace's Ecstasy modules and of their libraries (the XDK's among them) whose " +
        "names match `query`: packages, types, methods and properties, and the workspace's modules. A name matches the " +
        "declarations whose names contain it, ignoring case; a qualified name, as `Map.getOrDefault`, also needs the " +
        "names of what each is in to hold its first parts. Each line gives the declaration's qualified name, which the other tools take " +
        "as `symbol` (`ecstasy:maps.Map.getOrDefault`: the module, a colon, then the path), its kind, and its " +
        "path:line (1-based). The workspace's come first, then the libraries', closest first. `kind` and `scope` " +
        "narrow it; `limit` bounds how many it lists."

private object SearchArguments : ToolArguments() {
    val query by text("A name, or a qualified name such as Map.getOrDefault or ecstasy:maps.Map.")
    val kind by choice(KINDS, "Only declarations of this kind. module finds only the workspace's modules.").optional()
    val scope by choice<Scope>("The workspace's own declarations, its libraries', or all of them.").default(Scope.ALL)
    val limit by integer(LIMITS, "How many declarations to list at most.").default(50)
}
