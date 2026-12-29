package org.xvm.lsp.mcp

import org.eclipse.lsp4j.InlayHint
import org.eclipse.lsp4j.InlayHintKind
import org.eclipse.lsp4j.InlayHintParams
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.xvm.compiler.Lexer

/**
 * `xtc_inferred_types`: the types that the compiler infers for the declarations of a file, or of some of its lines,
 * that name none, as `val` and `var` do, and the return types of lambdas: the language server's type hints, each with
 * its `line:column`, the name it follows or `returns` at a lambda's `->`, and, at full `detail`, its source line.
 * Parameter names, the other hints, are left out.
 */
internal fun inferredTypesTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_INFERRED_TYPES, "Ecstasy inferred types", DESCRIPTION, InferredTypesArguments) { call ->
        val path = call[path]
        val detail = call[detail]
        val file = roots.resolve(path)
        if (!file.isFile || file.extension != "x") throw ToolError("`$path` is no Ecstasy (.x) file.")
        val server = workspace.ready(call)
        val uri = file.toURI().toString()
        val lines = server.sourceLines(uri)
        val first = call[line, 1..maxOf(1, lines.size)]
        val end = maxOf(first, lines.size)
        val last = call[endLine, first..end] ?: end
        val hints =
            server.textDocumentService
                .inlayHint(
                    InlayHintParams(TextDocumentIdentifier(uri), Range(Position(first - 1, 0), Position(last, 0))),
                ).answer()
                .orEmpty()
                .filter { it.kind == InlayHintKind.Type && it.position.line in first - 1..<last }
                .sortedWith(compareBy({ it.position.line }, { it.position.character }))
        val place =
            when {
                first == 1 && last >= lines.size -> "`${roots.shown(file)}`"
                first == last -> "line $first of `${roots.shown(file)}`"
                else -> "lines $first to $last of `${roots.shown(file)}`"
            }
        ToolResult.text(
            if (hints.isEmpty()) {
                "No inferred types in $place: each declaration there names its type, or it does not compile " +
                    "($XTC_DIAGNOSTICS lists its errors)."
            } else {
                val header = "${counted(hints.size, "inferred type")} in $place.\n"
                val shown =
                    hints
                        .asSequence()
                        .map {
                            "  ${it.shown(lines, detail)}\n"
                        }.fitting(TEXT_LIMIT - header.length - NOTICE_ROOM, length = String::length)
                header + shown.joinToString("") +
                    if (shown.size < hints.size) "Shown: ${shown.size} of ${hints.size}. Narrow with `line` and `endLine`.\n" else ""
            },
        )
    }

/**
 * The hint as the tool shows it: its line:column, the name before it and its type, or `returns` and the type at a lambda's
 * `->`, and at full [detail] its source line.
 */
private fun InlayHint.shown(
    lines: List<String>,
    detail: Detail,
): String {
    val source = lines.getOrNull(position.line).orEmpty()
    // the hint's label is the type after a colon, ": Square"
    val type = (if (label.isLeft) label.left else label.right.joinToString("") { it.value }).trim().removePrefix(":").trim()
    val shown =
        // a lambda's return type is the hint before its `->` that keeps a space after it, as a parameter's hint may be there too
        if (paddingRight == true && source.startsWith(ARROW, position.character)) {
            "returns $type"
        } else {
            source
                .take(position.character)
                .takeLastWhile(Lexer::isIdentifierPart)
                .takeIf(String::isNotEmpty)
                ?.let { "$it: $type" }
                ?: type
        }
    val line = "${position.line + 1}:${position.character + 1}  $shown"
    return if (detail == Detail.FULL && source.isNotBlank()) "$line    ${source.trim().cut(SOURCE_LINE_LIMIT)}" else line
}

/** Where the hint of a lambda's return type is. */
private const val ARROW = "->"

/** The room kept for the notice of a cut list. */
private const val NOTICE_ROOM = 100

private const val DESCRIPTION =
    "Lists the types that the compiler infers in an Ecstasy file for the declarations that name none, as `val` and " +
        "`var` declarations do, and lambdas' return types: each with its line:column (1-based), the name and its type, " +
        "or `returns` and a lambda's return type, and its source line. " +
        "`line` and `endLine`, 1-based and inclusive, narrow it to some of the file's lines. A file that does not " +
        "compile has none. `detail` concise leaves out the source lines."

private object InferredTypesArguments : ToolArguments() {
    val path by text("The .x file, relative to a workspace folder or absolute.")
    val line by integer(1..Int.MAX_VALUE, "The first line to list the types of, 1-based.").default(1)
    val endLine by integer(
        1..Int.MAX_VALUE,
        "The last line to list the types of, 1-based and inclusive; without it, the file's last.",
    ).optional()
    val detail by choice<Detail>("full gives each one's source line; concise its place, name and type.").default(Detail.FULL)
}
