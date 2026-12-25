package org.xvm.lsp.mcp

import org.eclipse.lsp4j.Location
import org.eclipse.lsp4j.ReferenceContext
import org.eclipse.lsp4j.ReferenceParams
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.xvm.lsp.protocol.QualifiedSymbol

/**
 * `xtc_references`: the uses of the declaration that a handle names ([declarations]), as the language server's Find
 * Usages finds them at its name: by file, each with its `line:column` and its source line. Overloads share a handle,
 * so `at`, one of their `path:line`s, picks one; a list cut at `limit` or at [TEXT_LIMIT] says what it left out.
 */
internal fun referencesTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool("xtc_references", "Ecstasy references", DESCRIPTION, SCHEMA) { call ->
        val arguments = call.arguments
        val symbol = arguments.text("symbol")
        val at = arguments.string("at")
        val limit = arguments.integer("limit", DEFAULT_LIMIT, 1..MAX_LIMIT)
        val server = workspace.ready(call)
        val declaration = chosen(symbol, at, server.declarations(symbol), roots)
        val lines = sourceLines(declaration.location.uri)
        val position = namePosition(lines, declaration.location.range.start, declaration.name)
        val uses =
            server.textDocumentService
                .references(ReferenceParams(TextDocumentIdentifier(declaration.location.uri), position, ReferenceContext(false)))
                .get()
                .orEmpty()
        ToolResult.text(listing(declaration, uses, limit, roots))
    }

/** The one of [declarations], all named [symbol], that [at] picks, or the only one; a tool error lists their places. */
private fun chosen(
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

private fun listing(
    declaration: QualifiedSymbol,
    uses: List<Location>,
    limit: Int,
    roots: Roots,
): String {
    val name = "`${declaration.qualifiedName}` (${roots.shown(declaration.location)})"
    if (uses.isEmpty()) return "No references to $name."
    val text = StringBuilder()
    text.append("${counted(uses.size, "reference")} to $name in ${counted(uses.distinctBy { it.uri }.size, "file")}.\n")
    val body = StringBuilder()
    var shown = 0
    val sorted = uses.sortedWith(compareBy({ roots.shown(it.uri) }, { it.range.start.line }, { it.range.start.character }))
    for ((uri, group) in sorted.take(limit).groupBy { it.uri }) {
        val lines = sourceLines(uri)
        val block =
            buildString {
                append('\n').append(roots.shown(uri)).append('\n')
                group.forEach { use ->
                    val start = use.range.start
                    val source =
                        lines
                            .getOrNull(start.line)
                            ?.trim()
                            ?.cut(LINE_LIMIT)
                            ?.let { "  $it" }
                            .orEmpty()
                    append("  ${start.line + 1}:${start.character + 1}").append(source).append('\n')
                }
            }
        if (text.length + body.length + block.length > TEXT_LIMIT) break
        body.append(block)
        shown += group.size
    }
    if (shown < uses.size) {
        text.append("Listed: $shown of ${uses.size}, by file." + if (shown == limit) " Raise `limit` for more.\n" else "\n")
    }
    return text.append(body).toString()
}

private fun String.cut(limit: Int): String = if (length <= limit) this else take(limit - 1) + "…"

private const val DEFAULT_LIMIT = 100
private const val MAX_LIMIT = 1000
private const val LINE_LIMIT = 160

/** The most characters of a listing, below a host's warning for a long result. */
private const val TEXT_LIMIT = 20_000

private const val DESCRIPTION =
    "Lists the uses of the Ecstasy declaration that `symbol` names, in the workspace's modules, by file: each with its " +
        "line:column (1-based) and its source line. Call it before changing a declaration. `symbol` is a qualified " +
        "name as xtc_search lists it, `ecstasy:maps.Map.getOrDefault`, or any end of it after a dot or the colon. " +
        "Overloads share a name: `at`, a path:line as xtc_search lists it, picks one. `limit` bounds how many it " +
        "lists (100 by default); a cut list says what it left out."

private val SCHEMA =
    """
    {
      "type": "object",
      "properties": {
        "symbol": {
          "type": "string",
          "minLength": 1,
          "description": "A qualified name as xtc_search lists it, such as ecstasy:maps.Map.getOrDefault, or an end of it."
        },
        "at": {
          "type": "string",
          "description": "The path:line of the declaration, as xtc_search lists it, when several share the name."
        },
        "limit": {
          "type": "integer",
          "minimum": 1,
          "maximum": 1000,
          "description": "How many uses to list at most; 100 by default."
        }
      },
      "required": ["symbol"],
      "additionalProperties": false
    }
    """.trimIndent()
