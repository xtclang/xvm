package org.xvm.lsp.mcp

import org.eclipse.lsp4j.Location
import org.eclipse.lsp4j.ReferenceContext
import org.eclipse.lsp4j.ReferenceParams
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.xvm.lsp.protocol.QualifiedSymbol
import org.xvm.lsp.server.XtcLanguageServer

/**
 * `xtc_references`: the uses of the declaration that a handle names ([declarations]), as the language server's Find
 * Usages finds them at its name: by file, each with its `line:column` and its source line. Overloads share a handle,
 * so `at`, one of their `path:line`s, picks one; a list cut at `limit` or at [TEXT_LIMIT] says what it left out.
 */
internal fun referencesTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_REFERENCES, "Ecstasy references", DESCRIPTION, SCHEMA) { call ->
        val arguments = call.arguments
        val symbol = arguments.text("symbol")
        val at = arguments.string("at")
        val limit = arguments.integer("limit", DEFAULT_LIMIT, 1..MAX_LIMIT)
        val detail = arguments.detail()
        val server = workspace.ready(call)
        val declaration = chosen(symbol, at, server.declarations(symbol), roots)
        val lines = server.sourceLines(declaration.location.uri)
        val position = namePosition(lines, declaration.location.range.start, declaration.name)
        val uses =
            server.textDocumentService
                .references(ReferenceParams(TextDocumentIdentifier(declaration.location.uri), position, ReferenceContext(false)))
                .answer()
                .orEmpty()
        ToolResult.text(server.locationListing(declaration, uses, "reference", "to", limit, detail, roots))
    }

/** The one of [declarations], all named [symbol], that [at] picks, or the only one; a tool error lists their places. */
internal fun chosen(
    symbol: String,
    at: String?,
    declarations: List<QualifiedSymbol>,
    roots: Roots,
): QualifiedSymbol {
    val places = declarations.joinToString("\n") { "  ${roots.shown(it.location)}" }
    if (at != null) {
        return declarations.singleOrNull { roots.shown(it.location) == at }
            ?: throw ToolError("No declaration named `$symbol` is at `$at`; those named so are at:\n$places")
    }
    return declarations.singleOrNull()
        ?: throw ToolError("${declarations.size} declarations are named `$symbol`, as overloads are; give `at`, one of:\n$places")
}

/**
 * [uses], what the language server found of [declaration], by file, at most [limit] of them, which a header counts as
 * [noun]s [relation] it, as "2 references to `Good:answer`": each with its line:column, and at full [detail] its source
 * line; a cut list says what it left out.
 */
internal fun XtcLanguageServer.locationListing(
    declaration: QualifiedSymbol,
    uses: List<Location>,
    noun: String,
    relation: String,
    limit: Int,
    detail: Detail,
    roots: Roots,
): String {
    val name = "`${declaration.qualifiedName}` (${roots.shown(declaration.location)})"
    if (uses.isEmpty()) return "No ${noun}s $relation $name."
    val header = "${counted(uses.size, noun)} $relation $name in ${counted(uses.distinctBy { it.uri }.size, "file")}.\n"
    val files =
        uses
            .sortedWith(compareBy({ roots.shown(it.uri) }, { it.range.start.line }, { it.range.start.character }))
            .take(limit)
            .groupBy { it.uri }
    val blocks =
        files.entries
            .asSequence()
            .map { (uri, group) -> if (detail == Detail.FULL) block(uri, group, roots) else places(uri, group, roots) }
            .fitting(TEXT_LIMIT - header.length)
    val shown = files.values.take(blocks.size).sumOf { it.size }
    val notice =
        when {
            shown == uses.size -> ""
            shown == limit -> "Listed: $shown of ${uses.size}, by file. Raise `limit` for more.\n"
            detail == Detail.FULL -> "Listed: $shown of ${uses.size}, by file. `detail` concise lists more, without their source lines.\n"
            else -> "Listed: $shown of ${uses.size}, by file.\n"
        }
    return header + notice + blocks.joinToString("")
}

/** The [uses] in the file at [uri] on one line: its path, then each one's line:column. */
private fun places(
    uri: String,
    uses: List<Location>,
    roots: Roots,
): String =
    uses.joinToString(", ", prefix = "  ${roots.shown(uri)}  ", postfix = "\n") {
        "${it.range.start.line + 1}:${it.range.start.character + 1}"
    }

/** The [uses] in the file at [uri], under its path, each with its line:column and its source line. */
private fun XtcLanguageServer.block(
    uri: String,
    uses: List<Location>,
    roots: Roots,
): String {
    val lines = sourceLines(uri)
    return uses.joinToString("", prefix = "\n${roots.shown(uri)}\n") { use ->
        val start = use.range.start
        val source =
            lines
                .getOrNull(start.line)
                ?.trim()
                ?.let { "  ${it.cut(LINE_LIMIT)}" }
                .orEmpty()
        "  ${start.line + 1}:${start.character + 1}$source\n"
    }
}

private const val DEFAULT_LIMIT = 100
private const val MAX_LIMIT = 1000
private const val LINE_LIMIT = 160

private const val DESCRIPTION =
    "Lists the uses of the Ecstasy declaration that `symbol` names, in the workspace's modules, by file: each with its " +
        "line:column (1-based) and its source line. Call it before changing a declaration. `symbol` is a qualified " +
        "name as $XTC_SEARCH lists it, `ecstasy:maps.Map.getOrDefault`, or any end of it after a dot or the colon. " +
        "Overloads share a name: `at`, a path:line as $XTC_SEARCH lists it, picks one. `limit` bounds how many it " +
        "lists (100 by default); a cut list says what it left out. `detail` concise gives a file's uses on one line, " +
        "without their source lines."

private val SCHEMA =
    """
    {
      "type": "object",
      "properties": {
        "symbol": {
          "type": "string",
          "minLength": 1,
          "description": "A qualified name as $XTC_SEARCH lists it, such as ecstasy:maps.Map.getOrDefault, or an end of it."
        },
        "at": {
          "type": "string",
          "description": "The path:line of the declaration, as $XTC_SEARCH lists it, when several share the name."
        },
        "limit": {
          "type": "integer",
          "minimum": 1,
          "maximum": 1000,
          "description": "How many uses to list at most; 100 by default."
        },
        "detail": {
          "type": "string",
          "enum": ["concise", "full"],
          "description": "full, the default, gives each use's source line; concise each file's uses on one line, as line:column."
        }
      },
      "required": ["symbol"],
      "additionalProperties": false
    }
    """.trimIndent()
