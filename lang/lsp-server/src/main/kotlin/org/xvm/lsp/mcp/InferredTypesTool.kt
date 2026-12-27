package org.xvm.lsp.mcp

import org.eclipse.lsp4j.InlayHint
import org.eclipse.lsp4j.InlayHintKind
import org.eclipse.lsp4j.InlayHintParams
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.TextDocumentIdentifier

/**
 * `xtc_inferred_types`: the types that the compiler infers for the declarations of a file, or of some of its lines,
 * that name none, as `val` and `var` do: the language server's type hints, each with its `line:column`, the name it
 * follows and, at full `detail`, its source line. Parameter names, the other hints, are left out.
 */
internal fun inferredTypesTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_INFERRED_TYPES, "Ecstasy inferred types", DESCRIPTION, SCHEMA) { call ->
        val arguments = call.arguments
        val path = arguments.text("path")
        val detail = arguments.detail()
        val file = roots.resolve(path)
        if (!file.isFile || file.extension != "x") throw ToolError("`$path` is no Ecstasy (.x) file.")
        val server = workspace.ready(call)
        val uri = server.uri(file)
        val lines = server.sourceLines(uri)
        val first = arguments.integer("line", 1, 1..maxOf(1, lines.size))
        val last = arguments.integer("endLine", maxOf(first, lines.size), first..maxOf(first, lines.size))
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

/** The hint as the tool shows it: its line:column, the name before it and its type, and at full [detail] its source line. */
private fun InlayHint.shown(
    lines: List<String>,
    detail: Detail,
): String {
    val source = lines.getOrNull(position.line).orEmpty()
    // the hint's label is the type after a colon, ": Square"
    val type = (if (label.isLeft) label.left else label.right.joinToString("") { it.value }).trim().removePrefix(":").trim()
    val name = NAME.find(source.take(position.character))?.value
    val line = "${position.line + 1}:${position.character + 1}  ${if (name == null) type else "$name: $type"}"
    return if (detail == Detail.FULL && source.isNotBlank()) "$line    ${source.trim().cut(LINE_LIMIT)}" else line
}

/** The name that ends where a type hint is, after the declaration's name. */
private val NAME = Regex("[\\w$]+$")

private const val LINE_LIMIT = 160

/** The room kept for the notice of a cut list. */
private const val NOTICE_ROOM = 100

private const val DESCRIPTION =
    "Lists the types that the compiler infers in an Ecstasy file for the declarations that name none, as `val` and " +
        "`var` declarations do: each with its line:column (1-based), the name and its type, and its source line. " +
        "`line` and `endLine`, 1-based and inclusive, narrow it to some of the file's lines. A file that does not " +
        "compile has none. `detail` concise leaves out the source lines."

private val SCHEMA =
    """
    {
      "type": "object",
      "properties": {
        "path": {
          "type": "string",
          "minLength": 1,
          "description": "The .x file, relative to a workspace folder or absolute."
        },
        "line": {
          "type": "integer",
          "minimum": 1,
          "description": "The first line to list the types of, 1-based; the file's first by default."
        },
        "endLine": {
          "type": "integer",
          "minimum": 1,
          "description": "The last line to list the types of, 1-based and inclusive; the file's last by default."
        },
        "detail": {
          "type": "string",
          "enum": ["concise", "full"],
          "description": "full, the default, gives each one's source line; concise its place, name and type."
        }
      },
      "required": ["path"],
      "additionalProperties": false
    }
    """.trimIndent()
