package org.xvm.lsp.mcp

import org.xvm.lsp.adapter.xdk.XdkSources
import org.xvm.lsp.model.Diagnostic

/**
 * `xtc_check_snippet`: the problems of a piece of Ecstasy that no file holds, compiled apart from the workspace against
 * its libraries ([org.xvm.lsp.server.XtcLanguageServer.checkSource]): a whole module, or the inside of one, which the
 * tool puts in a module of its own. Each problem is placed in the source as given.
 */
internal fun checkSnippetTool(workspace: McpWorkspace): McpTool =
    workspaceTool(XTC_CHECK_SNIPPET, "Ecstasy snippet check", DESCRIPTION, SnippetArguments) { call ->
        val source = call[source]
        // a snippet that is no module goes into one, a line above it
        val whole = XdkSources.declaredModule(source, NAME) != null
        val text = if (whole) source else "module $WRAPPER {\n$source\n}\n"
        val shift = if (whole) 0 else 1
        val server = workspace.ready(call)
        val problems =
            server
                .checkSource(text, NAME)
                .answer()
                .filter { it.severity == Diagnostic.Severity.ERROR || it.severity == Diagnostic.Severity.WARNING }
                .sortedWith(compareBy({ it.location.startLine }, { it.location.startColumn }))
        val lines = source.lines()
        ToolResult.text(
            if (problems.isEmpty()) {
                "The snippet compiles, with no errors or warnings" + if (whole) ".\n" else ", inside a module of its own.\n"
            } else {
                val errors = problems.count { it.severity == Diagnostic.Severity.ERROR }
                val warnings = problems.size - errors
                val counts =
                    listOfNotNull(
                        errors.takeIf { it > 0 }?.let { counted(it, "error") },
                        warnings.takeIf { it > 0 }?.let { counted(it, "warning") },
                    )
                val header = "The snippet has ${counts.joinToString(" and ")}" + (if (whole) "" else ", inside a module of its own") + ":\n"
                header + problems.joinToString("") { it.shown(lines, shift) }
            },
        )
    }

/**
 * The problem's place in the snippet as given, its severity, code and message, and its source line; `-` for a place
 * outside the snippet's lines, as one of the module that it goes into, or for none, as a crash of the compiler's has,
 * which the compiler puts at the start of the text without a span.
 */
private fun Diagnostic.shown(
    lines: List<String>,
    shift: Int,
): String {
    val placed = location.endLine > 0 || location.endColumn > 0
    val line = if (placed) location.startLine - shift else -1
    val place = if (line in lines.indices) "${line + 1}:${location.startColumn + 1}" else "-"
    // the compiler's message starts with its code, which the line has already
    val message = message.lines().first().removePrefix("$code: ")
    val code = code?.let { "  $it" }.orEmpty()
    val source =
        lines
            .getOrNull(line)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { "\n      ${it.cut(SOURCE_LINE_LIMIT)}" }
            .orEmpty()
    return "  $place  ${severity.name.lowercase()}$code  $message$source\n"
}

/** The name of the module that a snippet that is no module goes into. */
private const val WRAPPER = "Snippet"

/** The snippet's name, as its compile calls it. */
private const val NAME = "snippet.x"

private const val DESCRIPTION =
    "Compiles a piece of Ecstasy that no file holds and lists its errors and warnings: a whole module (`module Name " +
        "{ ... }`), or what goes inside one, such as a class or a method, which it compiles inside a module of its own. " +
        "It compiles against the libraries that the workspace compiles against, the XDK's among them, and changes no " +
        "file or diagnostic of the workspace. Use it to try how a construct is written; each problem has its " +
        "line:column (1-based) in the source as given, or `-` outside its lines or for no place."

private object SnippetArguments : ToolArguments() {
    val source by text("Ecstasy source: a whole module, or the declarations that go inside one.")
}
