package org.xvm.lsp.mcp

import org.eclipse.lsp4j.SymbolKind
import org.xvm.lsp.protocol.QualifiedSymbol
import org.xvm.lsp.protocol.SymbolsParams

/**
 * `xtc_search`: the declarations of the workspace and its libraries whose names a query asks for, as Go to Symbol finds
 * them (`xtc/symbols`), each by the qualified name that the other tools take, with its kind and its `path:line`. The
 * workspace's come first, then the libraries', each closest first; a list cut at `limit` or at [TEXT_LIMIT] says how
 * to narrow it.
 */
internal fun searchTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool("xtc_search", "Ecstasy symbol search", DESCRIPTION, SCHEMA) { call ->
        val arguments = call.arguments
        val query = arguments.text("query")
        val kind = arguments.get("kind")?.let { arguments.choice("kind", "", KINDS.keys) }
        val scope = arguments.choice("scope", "all", SCOPES)
        val limit = arguments.integer("limit", DEFAULT_LIMIT, 1..MAX_LIMIT)
        val server = workspace.ready(call)
        val found =
            server
                .symbols(SymbolsParams(query))
                .get()
                .filter { scope == "all" || it.library == (scope == "libraries") }
                .filter { kind == null || it.kind in KINDS.getValue(kind) }
        ToolResult.text(listing(query, found, limit, roots))
    }

private fun listing(
    query: String,
    found: List<QualifiedSymbol>,
    limit: Int,
    roots: Roots,
): String {
    if (found.isEmpty()) {
        return "No symbols for `$query`. A name finds the declarations whose names contain it, ignoring case; a qualified " +
            "name, as `Map.get`, also those whose containers' names hold its first parts."
    }
    val libraries = found.count { it.library }
    val text = StringBuilder(counted(found.size, "symbol")).append(" for `").append(query).append("`")
    if (libraries in 1 until found.size) text.append(": ${found.size - libraries} in the workspace, $libraries in libraries")
    text.append(".\n")
    val lines = StringBuilder()
    var shown = 0
    for (symbol in found.take(limit)) {
        val at = "${roots.shown(symbol.location.uri)}:${symbol.location.range.start.line + 1}"
        val line = "  ${symbol.qualifiedName}  ${kindName(symbol.kind)}  $at\n"
        if (text.length + lines.length + line.length > TEXT_LIMIT) break
        lines.append(line)
        shown++
    }
    if (shown < found.size) {
        text.append(
            "Listed: $shown of ${found.size}, closest first. Narrow with `kind` or `scope`, or qualify the query" +
                if (shown == limit) ", or raise `limit`.\n" else ".\n",
        )
    }
    return text.append(lines).toString()
}

/** The kind of a declaration, as the listing names it. */
private fun kindName(kind: SymbolKind): String =
    when (kind) {
        SymbolKind.Constant -> "const"
        SymbolKind.TypeParameter -> "type parameter"
        else -> kind.name.lowercase()
    }

/** The `kind` argument's values, by the kinds of declaration that each lists. */
private val KINDS =
    linkedMapOf(
        "module" to setOf(SymbolKind.Module),
        "package" to setOf(SymbolKind.Package),
        "type" to setOf(SymbolKind.Class, SymbolKind.Interface, SymbolKind.Enum, SymbolKind.Constant, SymbolKind.Struct),
        "method" to setOf(SymbolKind.Method, SymbolKind.Constructor, SymbolKind.Function),
        "property" to setOf(SymbolKind.Property, SymbolKind.Field),
    )

private val SCOPES = listOf("workspace", "libraries", "all")

private const val DEFAULT_LIMIT = 50
private const val MAX_LIMIT = 500

/** The most characters of a listing, below a host's warning for a long result. */
private const val TEXT_LIMIT = 20_000

private const val DESCRIPTION =
    "Finds the declarations of the workspace's Ecstasy modules and of their libraries (the XDK's among them) whose " +
        "names match `query`: modules, packages, types, methods and properties. A name matches the declarations whose " +
        "names contain it, ignoring case; a qualified name, as `Map.getOrDefault`, also needs the names of what each " +
        "is in to hold its first parts. Each line gives the declaration's qualified name, which the other tools take " +
        "as `symbol` (`ecstasy:maps.Map.getOrDefault`: the module, a colon, then the path), its kind, and its " +
        "path:line (1-based). The workspace's come first, then the libraries', closest first. `kind` and `scope` " +
        "narrow it; `limit` bounds how many it lists (50 by default)."

private val SCHEMA =
    """
    {
      "type": "object",
      "properties": {
        "query": {
          "type": "string",
          "minLength": 1,
          "description": "A name, or a qualified name such as Map.getOrDefault or ecstasy:maps.Map."
        },
        "kind": {
          "type": "string",
          "enum": ["module", "package", "type", "method", "property"],
          "description": "Only declarations of this kind; any kind by default."
        },
        "scope": {
          "type": "string",
          "enum": ["workspace", "libraries", "all"],
          "description": "The workspace's own declarations, its libraries', or both; both by default."
        },
        "limit": {
          "type": "integer",
          "minimum": 1,
          "maximum": 500,
          "description": "How many declarations to list at most; 50 by default."
        }
      },
      "required": ["query"],
      "additionalProperties": false
    }
    """.trimIndent()
