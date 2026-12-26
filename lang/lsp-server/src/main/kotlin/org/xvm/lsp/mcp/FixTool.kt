package org.xvm.lsp.mcp

import com.google.gson.JsonObject
import org.eclipse.lsp4j.CodeAction
import org.eclipse.lsp4j.CodeActionContext
import org.eclipse.lsp4j.CodeActionParams
import org.eclipse.lsp4j.CodeActionTriggerKind
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.xvm.lsp.server.ClientPresentation

/**
 * `xtc_fix`: the code actions that the language server offers at a place or a selection of a file, its quick fixes and
 * refactorings, as an editor's light bulb lists them. With `title` it applies the one of that title: it writes the
 * files that its edit changes ([FileEdits], where writing them rather than answering with the edit is a design choice),
 * and answers with a diff of what it wrote.
 */
internal fun fixTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_FIX, "Ecstasy fix", DESCRIPTION, SCHEMA, ToolHints.EDITS) { call ->
        val arguments = call.arguments
        val path = arguments.text("path")
        val file = roots.resolve(path)
        if (!file.isFile) throw ToolError("`$path` is a folder; give a file.")
        val server = workspace.ready(call)
        val uri = server.uri(file)
        val selection = selection(arguments, server.sourceText(uri).orEmpty().lines())
        val title = arguments.string("title")
        val detail = arguments.detail()
        val place = "${roots.shown(file)}:${selection.shown}"
        val context = CodeActionContext(emptyList()).apply { triggerKind = CodeActionTriggerKind.Invoked }
        val params = CodeActionParams(TextDocumentIdentifier(uri), selection.range, context)

        fun actions() =
            server.textDocumentService
                .codeAction(params)
                .answer()
                .mapNotNull { it.right }
                .filter { it.disabled == null }
        if (title == null) return@workspaceTool ToolResult.text(listing(place, actions()))
        // the actions are asked again under the lock, so that the edit applied is of the files as they are
        workspace.editing {
            val actions = actions()
            val action =
                actions.firstOrNull { it.title == title }
                    ?: throw ToolError("No action at $place is titled `$title`.\n" + listing(place, actions))
            // an editor's client may have the server leave the edit to a request of its own
            val resolved = if (action.edit == null) server.textDocumentService.resolveCodeAction(action).answer() else action
            val edit = resolved.edit ?: throw ToolError("`$title` has no edit for $XTC_FIX to write.")
            val edits = workspace.edits(edit, roots, "Call $XTC_FIX again.")
            if (edits.isEmpty) return@editing ToolResult.text("Applying `$title` at $place changes nothing.")
            workspace.write(edits, roots)
            // a safe delete of what modules outside the workspace may use says so, as a command that an editor shows
            val notes =
                listOfNotNull(
                    action.command
                        ?.takeIf { it.command == ClientPresentation.OUTSIDE_USES }
                        ?.arguments
                        ?.firstOrNull() as? String,
                )
            ToolResult.text(edits.answer("Applied `$title` at $place: ${edits.counts()}.", notes, detail, roots))
        }
    }

/** A place or a selection of a file, as LSP's [range], and as the tool [shown]s it, as `3:5 to 4:10`, 1-based. */
private data class Selection(
    val range: Range,
    val shown: String,
)

/**
 * The selection that the arguments give of a file of [lines]: `line` and `column`, a place, or with `endLine` and
 * `endColumn`, a selection from it; a line without a column stands for all of it, from its start or to its end.
 */
private fun selection(
    arguments: JsonObject,
    lines: List<String>,
): Selection {
    fun length(line: Int) = lines.getOrNull(line - 1)?.length ?: 0
    val line = arguments.integer("line", 1..lines.size)
    val endLine = if (arguments.has("endLine")) arguments.integer("endLine", line..lines.size) else line
    val column = if (arguments.has("column")) arguments.integer("column", 1..length(line) + 1) else null
    val endColumn = if (arguments.has("endColumn")) arguments.integer("endColumn", 1..length(endLine) + 1) else null
    val start = Position(line - 1, (column ?: 1) - 1)
    val end =
        when {
            endColumn != null -> Position(endLine - 1, endColumn - 1)
            column != null && endLine == line -> start
            else -> Position(endLine - 1, length(endLine))
        }
    if (end.line == start.line && end.character < start.character) throw ToolError("`endColumn` is before `column`.")
    val from = column?.let { "$line:$it" } ?: "$line"
    val to =
        when {
            endColumn != null -> " to $endLine:$endColumn"
            endLine != line -> " to $endLine"
            else -> ""
        }
    return Selection(Range(start, end), from + to)
}

/** The [actions] at [place], each by its title and kind, as `title` takes them. */
private fun listing(
    place: String,
    actions: List<CodeAction>,
): String {
    if (actions.isEmpty()) {
        return "No fixes or refactorings at $place. A quick fix is offered where its problem is, as $XTC_DIAGNOSTICS lists it."
    }
    val listed = actions.joinToString("") { "  ${it.title}  ${it.kind}${if (it.isPreferred == true) ", preferred" else ""}\n" }
    return "${counted(actions.size, "action")} at $place:\n$listed" + "Give one's title as `title`, and $XTC_FIX applies it."
}

private const val DESCRIPTION =
    "Lists the quick fixes and refactorings that the Ecstasy language server offers at a place or a selection of a " +
        "file, as an editor's light bulb does, or applies one and writes the files that it changes. `path` is the " +
        "file; `line` and `column` (1-based) a place in it, and `endLine` and `endColumn` the end of a selection, " +
        "as extracting a method takes; without `column`, the whole line. Without `title` it lists the actions there, " +
        "each with its kind, and writes nothing; with `title`, one of those listed, it applies that one, and answers " +
        "with a diff of what it wrote. The actions include imports, unused imports and locals, organize imports, " +
        "creating and implementing members, safe delete, extracting and inlining, and documentation comments. " +
        "`detail` concise gives each file's changed lines instead of the diff."

private val SCHEMA =
    """
    {
      "type": "object",
      "properties": {
        "path": {
          "type": "string",
          "minLength": 1,
          "description": "The file, relative to a workspace folder or absolute."
        },
        "line": {
          "type": "integer",
          "minimum": 1,
          "description": "The line, 1-based; all of it without `column`."
        },
        "column": {
          "type": "integer",
          "minimum": 1,
          "description": "The column in `line`, 1-based."
        },
        "endLine": {
          "type": "integer",
          "minimum": 1,
          "description": "The last line of a selection; `line` by default."
        },
        "endColumn": {
          "type": "integer",
          "minimum": 1,
          "description": "The column in `endLine` where a selection ends, 1-based, after its last character."
        },
        "title": {
          "type": "string",
          "minLength": 1,
          "description": "The title of the action to apply, as listed; without it, the actions are listed."
        },
        "detail": {
          "type": "string",
          "enum": ["concise", "full"],
          "description": "full, the default, gives the diff of each file; concise each file's changed lines."
        }
      },
      "required": ["path", "line"],
      "additionalProperties": false
    }
    """.trimIndent()
