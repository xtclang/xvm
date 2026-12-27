package org.xvm.lsp.mcp

import org.eclipse.lsp4j.Hover
import org.eclipse.lsp4j.HoverParams
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.xvm.lsp.adapter.xdk.declarationLines
import org.xvm.lsp.server.QualifiedSymbol
import org.xvm.lsp.server.XtcLanguageServer

/**
 * `xtc_describe`: the declaration that a handle names ([declarations]): its kind and `path:line`, its signature and
 * documentation as the language server's hover gives them at its name, and its source, up to [EXCERPT_LINES] lines.
 * Overloads share a handle, and each is described, up to [DECLARATION_LIMIT] of them; the rest are listed, and `at`, one
 * of their `path:line`s, picks one.
 */
internal fun describeTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_DESCRIBE, "Ecstasy declaration", DESCRIPTION, DescribeArguments) { call ->
        val symbol = call[symbol]
        val at = call[at]
        val detail = call[detail]
        val server = workspace.ready(call)
        server.withDeclarations(symbol, roots) { found ->
            val declarations = at?.let { listOf(found.items.at(it, symbol, roots)) } ?: found.items
            val header = if (declarations.size > 1) "${declarations.size} declarations are named `$symbol`, as overloads are.\n" else ""
            val described =
                declarations
                    .take(DECLARATION_LIMIT)
                    .asSequence()
                    .map { description(server, it, detail, roots) }
                    .fitting(TEXT_LIMIT - header.length, first = true, String::length)
            val rest = declarations.drop(described.size)
            ToolResult.text(
                buildString {
                    append(header)
                    described.forEach(::append)
                    if (rest.isNotEmpty()) {
                        appendLine("\nNot described here; give `at`, one of these places, for one of them:\n${rest.places(roots)}")
                    }
                    server.notSearched(found.unasked, roots).takeIf { it.isNotEmpty() }?.let { append("\n").append(it) }
                },
            )
        }
    }

/** [declaration] as the tool describes it: a line that names it, its hover, then, at full [detail], its source. */
private fun description(
    server: XtcLanguageServer,
    declaration: QualifiedSymbol,
    detail: Detail,
    roots: Roots,
): String {
    val start = declaration.location.range.start
    val hover =
        server.textDocumentService
            .hover(HoverParams(TextDocumentIdentifier(declaration.location.uri), start))
            .answer()
            ?.text()
            ?.takeIf { it.isNotEmpty() }
    return buildString {
        append('\n').append(declaration.qualifiedName).append("  ").append(kindName(declaration.kind))
        append("  ").append(roots.shown(declaration.location)).append('\n')
        append(hover ?: "The language server gives no signature or documentation for it.").append('\n')
        if (detail == Detail.FULL) server.sourceText(declaration.location.uri)?.let { append(source(it, start)) }
    }
}

/**
 * The source in [text] of the declaration whose name is at [name], each line with its number, at most [EXCERPT_LINES]; a
 * declaration that the parser does not find there ([declarationLines]) is its name's line alone.
 */
private fun source(
    text: String,
    name: Position,
): String {
    val lines = text.lines()
    val declared = declarationLines(text, name.line, name.character) ?: name.line..name.line
    val shown = declared.take(EXCERPT_LINES).filter { it in lines.indices }
    if (shown.isEmpty()) return ""
    val width = (shown.last() + 1).toString().length
    val rest = if (declared.last > shown.last()) "  … the declaration goes on to line ${declared.last + 1}.\n" else ""
    return shown.joinToString("", "\nSource:\n", rest) { "  ${(it + 1).toString().padStart(width)}  ${lines[it]}\n" }
}

/** The hover's contents as text: its markup, or its strings, one a line. */
private fun Hover.text(): String =
    if (contents.isRight) {
        contents.right.value.trim()
    } else {
        contents.left.joinToString("\n") { if (it.isLeft) it.left else it.right.value }.trim()
    }

/** How many declarations of one handle are described at most. */
private const val DECLARATION_LIMIT = 10

/** How many lines of a declaration's source are shown at most. */
private const val EXCERPT_LINES = 20

private const val DESCRIPTION =
    "Describes the Ecstasy declaration that `symbol` names: a package, type, method or property of the " +
        "workspace or of its libraries (the XDK's among them), or a module of the workspace. " +
        "It gives the declaration's kind and path:line (1-based), " +
        "its signature and documentation, and its source, up to $EXCERPT_LINES lines. `symbol` is a qualified name as $XTC_SEARCH " +
        "lists it, `ecstasy:maps.Map.getOrDefault`, or any end of it after a dot or the colon, `Map.getOrDefault`. " +
        "Overloads share a name, and the first $DECLARATION_LIMIT are described; `at`, a path:line as $XTC_SEARCH lists " +
        "it, picks one. A name that matches nothing is an error that lists near matches. " +
        "`detail` concise leaves out the source."

private object DescribeArguments : SymbolArguments() {
    val detail by choice<Detail>(
        "full gives the declaration's source too; concise only its kind, place, signature and documentation.",
    ).default(Detail.FULL)
}
