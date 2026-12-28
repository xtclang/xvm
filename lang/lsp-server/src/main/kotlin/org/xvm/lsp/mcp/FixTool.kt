package org.xvm.lsp.mcp

import org.eclipse.lsp4j.CodeAction
import org.eclipse.lsp4j.CodeActionContext
import org.eclipse.lsp4j.CodeActionParams
import org.eclipse.lsp4j.CodeActionTriggerKind
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.xvm.lsp.server.ClientPresentation
import org.xvm.lsp.server.XtcLanguageServer

/**
 * `xtc_fix`: the code actions that the language server offers at a place or a selection of a file, its quick fixes and
 * refactorings, as an editor's light bulb lists them. With `title` it applies the one of that title: it writes the
 * files that its edit changes ([FileEdits]), and answers with a diff of what it wrote.
 */
internal fun fixTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_FIX, "Ecstasy fix", DESCRIPTION, FixArguments, ToolHints.EDITS) { call ->
        val path = call[path]
        val file = roots.resolve(path)
        if (!file.isFile) throw ToolError("`$path` is a folder; give a file.")
        val title = call[title]
        val detail = call[detail]

        val place = "${roots.shown(file)}:${shown(call)}"

        fun offered(server: XtcLanguageServer): List<CodeAction> {
            server.checkCompiled()
            val context = CodeActionContext(emptyList()).apply { triggerKind = CodeActionTriggerKind.Invoked }
            // the text that the server answers for, which an editor may not have saved
            val uri = server.uri(file)
            val selection = selection(call, server.sourceText(uri).orEmpty().lines())
            val params = CodeActionParams(TextDocumentIdentifier(uri), selection, context)
            return server.textDocumentService
                .codeAction(params)
                .answer()
                .mapNotNull { it.right }
                .filter { it.disabled == null }
        }
        // listing the actions only reads
        if (title == null) return@workspaceTool settled { ToolResult.text(offered(workspace.ready(call)).listing(place)) }
        // the action to apply is asked for under the lock, so that its edit is of the files as they are
        workspace.editing {
            val server = workspace.ready(call)
            val known = workspace.known()
            val offered = offered(server)
            val titled = offered.filter { it.title == title }
            if (titled.size > 1) {
                throw ToolError(
                    "${titled.size} actions at $place are titled `$title`. Give one line, without `endLine`, or a `column` in it.",
                )
            }
            val action = titled.firstOrNull() ?: throw ToolError("No action at $place is titled `$title`.\n" + offered.listing(place))
            // an editor's client may have the server leave the edit to a request of its own
            val resolved = if (action.edit == null) server.textDocumentService.resolveCodeAction(action).answer() else action
            val edit = resolved.edit ?: throw ToolError("`$title` has no edit for $XTC_FIX to write.")
            val edits = workspace.edits(edit, roots, "Call $XTC_FIX without `title` to see what is there.")
            if (edits.isEmpty) return@editing ToolResult.text("Applying `$title` at $place changes nothing.")
            workspace.write(edits, roots, known)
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

/**
 * The selection that [call] gives of a file of [lines]: `line` and `column`, a place, or with `endLine` and
 * `endColumn`, a selection from it; a line without a column stands for all of it, from its start or to its end.
 */
private fun FixArguments.selection(
    call: ToolCall,
    lines: List<String>,
): Range {
    fun length(line: Int) = lines.getOrNull(line - 1)?.length ?: 0
    val line = call[line, 1..lines.size]
    val endLine = call[endLine, line..lines.size] ?: line
    val column = call[column, 1..length(line) + 1]
    val endColumn = call[endColumn, 1..length(endLine) + 1]
    val start = Position(line - 1, (column ?: 1) - 1)
    val end =
        when {
            endColumn != null -> Position(endLine - 1, endColumn - 1)
            column != null && endLine == line -> start
            else -> Position(endLine - 1, length(endLine))
        }
    if (end.line == start.line && end.character < start.character) throw ToolError("`endColumn` is before `column`.")
    return Range(start, end)
}

/** The place or selection that [call] gives, as `3:5 to 4:10`, 1-based. */
private fun FixArguments.shown(call: ToolCall): String {
    val line = call[line]
    val endLine = call[endLine] ?: line
    val from = call[column]?.let { "$line:$it" } ?: "$line"
    val endColumn = call[endColumn]
    return when {
        endColumn != null -> "$from to $endLine:$endColumn"
        endLine != line -> "$from to $endLine"
        else -> from
    }
}

/** The actions that the language server offers at [place], each by its title and kind, as `title` takes them. */
private fun List<CodeAction>.listing(place: String): String {
    if (isEmpty()) {
        return "No fixes or refactorings at $place. A quick fix is offered where its problem is, as $XTC_DIAGNOSTICS lists " +
            "it; $ON_A_NAME, with `column`; and most refactorings only while every module of the workspace compiles."
    }
    val listed = joinToString("") { "  ${it.title}  ${it.kind}${if (it.isPreferred == true) ", preferred" else ""}\n" }
    return "${counted(size, "action")} at $place:\n$listed" + "Give one's title as `title`, and $XTC_FIX applies it."
}

/** What the language server offers only at the name that it is about, which a whole line does not say. */
private const val ON_A_NAME = "safe delete, inlining and removing an unused local are offered on the name"

private const val DESCRIPTION =
    "Lists the quick fixes and refactorings that the Ecstasy language server offers at a place or a selection of a " +
        "file, as an editor's light bulb does, or applies one and writes the files that it changes. `path` is the " +
        "file; `line` and `column` (1-based) a place in it, and `endLine` and `endColumn` the end of a selection, " +
        "as extracting a method takes; without `column`, the whole line. Note that $ON_A_NAME, so give its `column`. " +
        "Without `title` it lists the actions there, each with its kind, and writes nothing; with `title`, one of those " +
        "listed, it applies that one, and answers with a diff of what it wrote. An edit moves the lines below it: list " +
        "the actions again before you apply another one in the same file. The actions include imports, unused " +
        "imports and locals, organize imports, " +
        "creating and implementing members, safe delete, extracting and inlining, and documentation comments. " +
        "`detail` concise gives the numbers of each file's changed lines instead of the diff."

private object FixArguments : ToolArguments() {
    val path by text("The file, relative to a workspace folder or absolute.")
    val line by integer(1..Int.MAX_VALUE, "The line, 1-based; all of it without `column`.")
    val column by integer(1..Int.MAX_VALUE, "The column in `line`, 1-based.").optional()
    val endLine by integer(1..Int.MAX_VALUE, "The last line of a selection; without it, `line`.").optional()
    val endColumn by integer(
        1..Int.MAX_VALUE,
        "The column in `endLine` where a selection ends, 1-based, after its last character.",
    ).optional()
    val title by text("The title of the action to apply, as listed; without it, the actions are listed.").optional()
    val detail by choice<Detail>(DIFF_DETAIL).default(Detail.FULL)
}
