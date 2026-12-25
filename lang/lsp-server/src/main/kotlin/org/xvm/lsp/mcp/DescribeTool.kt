package org.xvm.lsp.mcp

import org.eclipse.lsp4j.Hover
import org.eclipse.lsp4j.HoverParams
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.xvm.lsp.protocol.QualifiedSymbol
import org.xvm.lsp.server.XtcLanguageServer
import java.io.IOException

/**
 * `xtc_describe`: the declaration that a handle names ([declarations]): its kind and `path:line`, its signature and
 * documentation as the language server's hover gives them at its name, and its source, up to [EXCERPT_LINES] lines.
 * Overloads share a handle, and each is described, up to [DECLARATION_LIMIT] of them; the rest are listed.
 */
internal fun describeTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool("xtc_describe", "Ecstasy declaration", DESCRIPTION, SCHEMA) { call ->
        val symbol = call.arguments.text("symbol")
        val server = workspace.ready(call)
        val declarations = server.declarations(symbol)
        val text = StringBuilder()
        if (declarations.size > 1) text.append("${declarations.size} declarations are named `$symbol`, as overloads are.\n")
        var described = 0
        for (declaration in declarations.take(DECLARATION_LIMIT)) {
            val block = description(server, declaration, roots)
            if (described > 0 && text.length + block.length > TEXT_LIMIT) break
            text.append(block)
            described++
        }
        if (described < declarations.size) {
            text.append("\nNot described here, ask for each by its place:\n")
            declarations.drop(described).forEach { text.append("  ${it.qualifiedName}  ${roots.shown(it.location)}\n") }
        }
        ToolResult.text(text.toString())
    }

/** [declaration] as the tool describes it: a line that names it, its hover, then its source. */
private fun description(
    server: XtcLanguageServer,
    declaration: QualifiedSymbol,
    roots: Roots,
): String {
    val lines = sourceLines(declaration.location.uri)
    val start = declaration.location.range.start
    val hover =
        server.textDocumentService
            .hover(HoverParams(TextDocumentIdentifier(declaration.location.uri), namePosition(lines, start, declaration.name)))
            .get()
            ?.text()
            ?.takeIf { it.isNotEmpty() }
    return buildString {
        append('\n').append(declaration.qualifiedName).append("  ").append(kindName(declaration.kind))
        append("  ").append(roots.shown(declaration.location)).append('\n')
        append(hover ?: "The language server gives no signature or documentation for it.").append('\n')
        val excerpt = excerpt(lines, start.line)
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

/** The lines of the file of [uri], or none when it is no file on disk that can be read. */
private fun sourceLines(uri: String): List<String> =
    try {
        Roots
            .file(uri)
            ?.takeIf { it.isFile }
            ?.readLines()
            .orEmpty()
    } catch (_: IOException) {
        emptyList()
    }

/** Where [name] is written first, at or after [start], within a few lines; [start] itself when it is not found. */
private fun namePosition(
    lines: List<String>,
    start: Position,
    name: String,
): Position {
    val word = Regex("(?<![\\w$])${Regex.escape(name)}(?![\\w$])")
    for (line in start.line until minOf(lines.size, start.line + NAME_LINES)) {
        val from = if (line == start.line) start.character else 0
        word.find(lines[line], from)?.let { return Position(line, it.range.first) }
    }
    return start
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
    var depth = 0
    var opened = false
    for (index in first..line) {
        for (char in lines[index]) {
            when (char) {
                '{' -> {
                    depth++
                    opened = true
                }

                '}' -> depth--
            }
        }
        if (index == line) return (opened && depth <= 0) || (!opened && lines[index].trimEnd().endsWith(';'))
    }
    return false
}

/** How many declarations of one handle are described at most. */
private const val DECLARATION_LIMIT = 10

/** How many lines of a declaration's source are shown at most. */
private const val EXCERPT_LINES = 20

/** How many lines after a declaration's start its name is looked for. */
private const val NAME_LINES = 5

/** The most characters of a description, below a host's warning for a long result. */
private const val TEXT_LIMIT = 20_000

private const val DESCRIPTION =
    "Describes the Ecstasy declaration that `symbol` names: a module, package, type, method or property of the " +
        "workspace or of its libraries (the XDK's among them). It gives the declaration's kind and path:line (1-based), " +
        "its signature and documentation, and its source, up to 20 lines. `symbol` is a qualified name as xtc_search " +
        "lists it, `ecstasy:maps.Map.getOrDefault`, or any end of it after a dot or the colon, `Map.getOrDefault`. " +
        "Overloads share a name, and each is described. A name that matches nothing is an error that lists near matches."

private val SCHEMA =
    """
    {
      "type": "object",
      "properties": {
        "symbol": {
          "type": "string",
          "minLength": 1,
          "description": "A qualified name as xtc_search lists it, such as ecstasy:maps.Map.getOrDefault, or an end of it, such as Map.getOrDefault."
        }
      },
      "required": ["symbol"],
      "additionalProperties": false
    }
    """.trimIndent()
