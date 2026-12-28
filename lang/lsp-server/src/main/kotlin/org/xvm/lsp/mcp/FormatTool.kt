package org.xvm.lsp.mcp

import org.xvm.lsp.cli.formatted

/**
 * `xtc_format`: formats the Ecstasy files that its paths name as the formatter command does ([formatted]), each with
 * its `.editorconfig` files' settings, and writes those that change ([FileEdits]), answering with a diff of what it
 * wrote and the files that the formatter refuses, which it leaves as they are. A folder stands for its `.x` files that
 * the workspace's walk finds, without what it leaves out, as build outputs.
 */
internal fun formatTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_FORMAT, "Ecstasy format", DESCRIPTION, FormatArguments, ToolHints.EDITS.copy(idempotent = true)) { call ->
        val paths = call[paths]
        val detail = call[detail]
        workspace.editing {
            workspace.ready(call)
            val known = workspace.known()
            val files = paths.flatMap(roots::sources).distinct()
            if (files.isEmpty()) throw ToolError("No .x files in ${paths.joinToString { "`$it`" }}.")
            val formatted = files.map { formatted(it.toPath(), roots.read(it)) }
            val refused = formatted.filter { it.refusal != null }
            val edits =
                FileEdits(
                    formatted.filter { it.changed }.map { FileEdits.TextChange(it.file.toFile(), it.text, it.formatted) },
                    emptyList(),
                )
            val notes =
                refused.take(REFUSED_LISTED).map { "Not formatted: ${roots.shown(it.file.toFile())}: ${it.refusal}" } +
                    listOfNotNull((refused.size - REFUSED_LISTED).takeIf { it > 0 }?.let { "Not formatted: ${counted(it, "more file")}" })
            val unchanged = files.size - refused.size - edits.texts.size
            if (edits.isEmpty) {
                val headline = if (unchanged == 0) "No file formatted." else "${counted(unchanged, "file")} formatted already."
                return@editing ToolResult.text((listOf(headline) + notes).joinToString("\n", postfix = "\n"))
            }
            workspace.write(edits, roots, known)
            val formattedFiles = counted(files.size - refused.size, "file")
            val headline =
                "Formatted $formattedFiles: ${edits.counts()}" + if (unchanged > 0) ", $unchanged already formatted." else "."
            ToolResult.text(edits.answer(headline, notes, detail, roots))
        }
    }

/** How many of the files that the formatter refuses an answer names. */
private const val REFUSED_LISTED = 20

private const val DESCRIPTION =
    "Formats Ecstasy files as the formatter command does, each with its .editorconfig files' settings, " +
        "and writes those that change. `paths` names files or folders, relative to a workspace folder or absolute; a " +
        "folder stands for its .x files, without build outputs. Answers with a diff of what it wrote, and lists the " +
        "files that it leaves as they are because the formatter refuses them, as one that does not lex. Formatting " +
        "the same files again changes nothing. `detail` concise gives the numbers of each file's changed lines instead of the diff."

private object FormatArguments : ToolArguments() {
    val paths by strings("The files or folders to format, relative to a workspace folder or absolute.", min = 1)
    val detail by choice<Detail>(DIFF_DETAIL).default(Detail.FULL)
}
