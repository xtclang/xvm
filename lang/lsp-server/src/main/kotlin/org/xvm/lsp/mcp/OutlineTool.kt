package org.xvm.lsp.mcp

import org.eclipse.lsp4j.DocumentSymbol
import org.eclipse.lsp4j.DocumentSymbolParams
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.WorkspaceDiagnosticParams
import org.xvm.lsp.server.XtcLanguageServer
import java.io.File

/**
 * `xtc_outline`: the declarations of a file, of the files under a folder, or of a module's files, as a tree to `depth`,
 * each with its kind and its line, and its signature when the language server's document symbols give one. A
 * declaration whose members `depth` leaves out says how many it has; a listing past [TEXT_LIMIT] says how many files
 * it shows.
 */
internal fun outlineTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool("xtc_outline", "Ecstasy outline", DESCRIPTION, SCHEMA) { call ->
        val arguments = call.arguments
        val path = arguments.string("path")
        val module = arguments.string("module")
        if ((path == null) == (module == null)) throw ToolError("Give `path` or `module`, one of the two.")
        val depth = arguments.integer("depth", DEFAULT_DEPTH, 1..MAX_DEPTH)
        val server = workspace.ready(call)
        val (subject, files) = if (path != null) sources(path, roots) else sources(server, module!!, roots)
        // a workspace pull leaves each module's analysis current with the disk, which the outline is read from
        server.workspaceDiagnostics(WorkspaceDiagnosticParams(emptyList())).get()
        ToolResult.text(outline(server, subject, files, depth, roots))
    }

/** What [path] names, and its Ecstasy sources: the file, or the files under the folder, in path order. */
private fun sources(
    path: String,
    roots: Roots,
): Pair<String, List<File>> {
    val file = roots.resolve(path)
    val files =
        if (file.isFile) {
            listOf(file)
        } else {
            file
                .walk()
                .filter { it.isFile && it.extension == "x" }
                .sortedBy { it.path }
                .toList()
        }
    if (files.isEmpty()) throw ToolError("`$path` holds no Ecstasy source (.x).")
    return "`${roots.shown(file)}`" to files
}

/** The module named [module], and its sources: the module's file, then those under its folder, in path order. */
private fun sources(
    server: XtcLanguageServer,
    module: String,
    roots: Roots,
): Pair<String, List<File>> {
    val modules = server.compilerSourceModules().get()
    val root =
        modules.firstOrNull { it.name == module }?.let { Roots.file(it.uri) }
            ?: throw ToolError(
                "No module of the workspace is named `$module`" +
                    if (modules.isEmpty()) "; it has none." else "; its modules: ${modules.map { it.name }.sorted().joinToString()}.",
            )
    val folder = File(root.parentFile, root.nameWithoutExtension)
    val nested =
        folder
            .walk()
            .filter { it.isFile && it.extension == "x" }
            .sortedBy { it.path }
            .toList()
    return "module `$module` (${roots.shown(root)})" to listOf(root) + nested
}

private fun outline(
    server: XtcLanguageServer,
    subject: String,
    files: List<File>,
    depth: Int,
    roots: Roots,
): String {
    val text = StringBuilder()
    var shown = 0
    for (file in files) {
        val uri = file.toURI().toString()
        val symbols =
            server.textDocumentService
                .documentSymbol(DocumentSymbolParams(TextDocumentIdentifier(uri)))
                .get()
                .mapNotNull { if (it.isRight) it.right else null }
        val block =
            buildString {
                append('\n').append(roots.shown(file)).append('\n')
                if (symbols.isEmpty()) append("  No declarations; xtc_diagnostics says whether it compiles.\n")
                symbols.forEach { tree(it, 1, depth) }
            }
        if (text.length + block.length > TEXT_LIMIT) break
        text.append(block)
        shown++
    }
    val header =
        if (files.size == 1) {
            "Outline of $subject, to depth $depth.\n"
        } else {
            "Outline of $subject: ${counted(files.size, "file")}, to depth $depth." +
                (if (shown < files.size) " Listed: $shown of them, in path order; narrow `path`, or lower `depth`." else "") + "\n"
        }
    return header + text
}

/** [symbol] at [level], and its members to [depth]; one that leaves members out says how many. */
private fun StringBuilder.tree(
    symbol: DocumentSymbol,
    level: Int,
    depth: Int,
) {
    val members = symbol.children.orEmpty()
    append("  ".repeat(level)).append(symbol.name).append("  ").append(kindName(symbol.kind))
    append("  line ").append(symbol.range.start.line + 1)
    symbol.detail?.takeIf { it.isNotBlank() && it != symbol.name }?.let { append("  ").append(it) }
    if (level == depth && members.isNotEmpty()) append("  +").append(counted(members.size, "member"))
    append('\n')
    if (level < depth) members.forEach { tree(it, level + 1, depth) }
}

private const val DEFAULT_DEPTH = 3
private const val MAX_DEPTH = 10

/** The most characters of an outline, below a host's warning for a long result. */
private const val TEXT_LIMIT = 20_000

private const val DESCRIPTION =
    "Outlines Ecstasy sources: the declarations of a file, of the files under a folder (`path`), or of a module's " +
        "files (`module`, a name as xtc_status lists it), as a tree: each with its kind and its line (1-based); " +
        "xtc_describe gives one's signature and documentation. `depth` bounds the tree (3 by default: a module, its " +
        "classes, their members); a declaration whose members it leaves out says how many. The outline is of the " +
        "files as they are on disk."

private val SCHEMA =
    """
    {
      "type": "object",
      "properties": {
        "path": {
          "type": "string",
          "minLength": 1,
          "description": "A file or folder of the workspace, relative to a workspace folder or absolute."
        },
        "module": {
          "type": "string",
          "minLength": 1,
          "description": "A module's name, as xtc_status lists it, instead of path."
        },
        "depth": {
          "type": "integer",
          "minimum": 1,
          "maximum": 10,
          "description": "How deep the tree goes; 3 by default."
        }
      },
      "additionalProperties": false
    }
    """.trimIndent()
