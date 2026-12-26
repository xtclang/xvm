package org.xvm.lsp.mcp

import org.eclipse.lsp4j.Hover
import org.eclipse.lsp4j.HoverParams
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.xvm.lsp.protocol.QualifiedSymbol
import org.xvm.lsp.server.XtcLanguageServer

/**
 * `xtc_describe`: the declaration that a handle names ([declarations]): its kind and `path:line`, its signature and
 * documentation as the language server's hover gives them at its name, and its source, up to [EXCERPT_LINES] lines.
 * Overloads share a handle, and each is described, up to [DECLARATION_LIMIT] of them; the rest are listed.
 */
internal fun describeTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_DESCRIBE, "Ecstasy declaration", DESCRIPTION, SCHEMA) { call ->
        val symbol = call.arguments.text("symbol")
        val detail = call.arguments.detail()
        val server = workspace.ready(call)
        val declarations = server.declarations(symbol)
        val header = if (declarations.size > 1) "${declarations.size} declarations are named `$symbol`, as overloads are.\n" else ""
        val described =
            declarations
                .take(DECLARATION_LIMIT)
                .asSequence()
                .map { description(server, it, detail, roots) }
                .fitting(TEXT_LIMIT - header.length, first = true)
        val rest = declarations.drop(described.size)
        ToolResult.text(
            buildString {
                append(header)
                described.forEach(::append)
                if (rest.isNotEmpty()) {
                    appendLine("\nNot described here, ask for each by its place:")
                    rest.forEach { appendLine("  ${it.qualifiedName}  ${roots.shown(it.location)}") }
                }
            },
        )
    }

/** [declaration] as the tool describes it: a line that names it, its hover, then, at full [detail], its source. */
private fun description(
    server: XtcLanguageServer,
    declaration: QualifiedSymbol,
    detail: Detail,
    roots: Roots,
): String {
    val lines = server.sourceLines(declaration.location.uri)
    val start = declaration.location.range.start
    val hover =
        server.textDocumentService
            .hover(HoverParams(TextDocumentIdentifier(declaration.location.uri), namePosition(lines, start, declaration.name)))
            .answer()
            ?.text()
            ?.takeIf { it.isNotEmpty() }
    return buildString {
        append('\n').append(declaration.qualifiedName).append("  ").append(kindName(declaration.kind))
        append("  ").append(roots.shown(declaration.location)).append('\n')
        append(hover ?: "The language server gives no signature or documentation for it.").append('\n')
        val excerpt = if (detail == Detail.FULL) excerpt(lines, start.line) else emptyList()
        if (excerpt.isNotEmpty()) {
            append("\nSource:\n")
            val width = (excerpt.last().first + 1).toString().length
            excerpt.forEach { (index, line) ->
                append("  ")
                    .append((index + 1).toString().padStart(width))
                    .append("  ")
                    .append(line)
                    .append('\n')
            }
            val end = excerpt.last().first
            if (end + 1 < lines.size && !closes(lines, start.line, end)) append("  … the declaration goes on after line ${end + 1}.\n")
        }
    }
}

/** The hover's contents as text: its markup, or its strings, one a line. */
private fun Hover.text(): String =
    if (contents.isRight) {
        contents.right.value.trim()
    } else {
        contents.left.joinToString("\n") { if (it.isLeft) it.left else it.right.value }.trim()
    }

/**
 * The declaration's lines from [first], as (index, text): up to the line that closes its first brace, or that ends it
 * with a semicolon before any brace opens, and at most [EXCERPT_LINES].
 */
private fun excerpt(
    lines: List<String>,
    first: Int,
): List<Pair<Int, String>> {
    if (first !in lines.indices) return emptyList()
    val end = (first until minOf(lines.size, first + EXCERPT_LINES)).firstOrNull { closes(lines, first, it) }
    val last = end ?: minOf(lines.size, first + EXCERPT_LINES) - 1
    return (first..last).map { it to lines[it] }
}

/** Whether the declaration that starts at line [first] ends at line [line]: its braces close there, or a semicolon ends it. */
private fun closes(
    lines: List<String>,
    first: Int,
    line: Int,
): Boolean {
    val text = lines.subList(first, line + 1).joinToString("\n")
    val opens = text.count { it == '{' }
    return if (opens > 0) text.count { it == '}' } >= opens else lines[line].trimEnd().endsWith(';')
}

/** How many declarations of one handle are described at most. */
private const val DECLARATION_LIMIT = 10

/** How many lines of a declaration's source are shown at most. */
private const val EXCERPT_LINES = 20

private const val DESCRIPTION =
    "Describes the Ecstasy declaration that `symbol` names: a module, package, type, method or property of the " +
        "workspace or of its libraries (the XDK's among them). It gives the declaration's kind and path:line (1-based), " +
        "its signature and documentation, and its source, up to 20 lines. `symbol` is a qualified name as $XTC_SEARCH " +
        "lists it, `ecstasy:maps.Map.getOrDefault`, or any end of it after a dot or the colon, `Map.getOrDefault`. " +
        "Overloads share a name, and each is described. A name that matches nothing is an error that lists near matches. " +
        "`detail` concise leaves out the source."

private val SCHEMA =
    """
    {
      "type": "object",
      "properties": {
        "symbol": {
          "type": "string",
          "minLength": 1,
          "description": "A qualified name as $XTC_SEARCH lists it, such as ecstasy:maps.Map.getOrDefault, or an end of it, such as Map.getOrDefault."
        },
        "detail": {
          "type": "string",
          "enum": ["concise", "full"],
          "description": "full, the default, gives the declaration's source too; concise its kind, place, signature and documentation."
        }
      },
      "required": ["symbol"],
      "additionalProperties": false
    }
    """.trimIndent()
