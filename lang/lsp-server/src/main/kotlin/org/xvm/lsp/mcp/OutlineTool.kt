package org.xvm.lsp.mcp

import org.eclipse.lsp4j.DocumentSymbol
import org.eclipse.lsp4j.DocumentSymbolParams
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.WorkspaceDiagnosticParams
import org.xvm.lsp.adapter.xdk.XdkSources
import org.xvm.lsp.server.XtcLanguageServer
import java.io.File

/**
 * `xtc_outline`: the declarations of a file, of the files under a folder, or of a module's files, as a tree to `depth`,
 * each with its kind and its line, and its signature when the language server's document symbols give one. A
 * declaration whose members `depth` leaves out says how many it has; a listing past [TEXT_LIMIT] says where it is cut.
 */
internal fun outlineTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_OUTLINE, "Ecstasy outline", DESCRIPTION, OutlineArguments) { call ->
        val path = call[path]
        val module = call[module]
        val named: (XtcLanguageServer) -> Pair<String, List<File>> =
            when {
                path != null && module == null -> { _ -> sources(path, roots) }
                module != null && path == null -> { server -> sources(server, module, roots) }
                else -> throw ToolError("Give `path` or `module`, one of the two.")
            }
        val depth = call[depth]
        val server = workspace.ready(call)
        val (subject, files) = named(server)
        // a workspace pull leaves each module's analysis current with the disk, which the outline is read from
        server.workspaceDiagnostics(WorkspaceDiagnosticParams(emptyList())).answer()
        server.checkCompiled()
        ToolResult.text(outline(server, subject, files, depth, roots))
    }

/** What [path] names, and its Ecstasy sources, in path order. */
private fun sources(
    path: String,
    roots: Roots,
): Pair<String, List<File>> {
    val files = roots.sources(path).ifEmpty { throw ToolError("`$path` holds no Ecstasy source (.x).") }
    return "`${roots.shown(roots.resolve(path))}`" to files
}

/** The module named [module], and its sources: the module's file, then those under its folder, in path order. */
private fun sources(
    server: XtcLanguageServer,
    module: String,
    roots: Roots,
): Pair<String, List<File>> {
    val declared = server.sourceModule(module)
    val root = XdkSources.file(declared.uri) ?: throw ToolError("The module `$module` is in no file: ${declared.uri}")
    val (files, _) = XdkSources.sourceFiles(root, emptySet()) { false }
    return "module `$module` (${roots.shown(root)})" to listOf(root) + (files - root).sorted()
}

private fun outline(
    server: XtcLanguageServer,
    subject: String,
    files: List<File>,
    depth: Int,
    roots: Roots,
): String {
    val blocks = files.asSequence().map { block(server, it, depth, roots) }.fitting(TEXT_LIMIT, length = String::length)
    val header =
        when (files.size) {
            1 -> "Outline of $subject, to depth $depth.\n"
            else -> "Outline of $subject: ${counted(files.size, "file")}, to depth $depth.\n"
        }
    // the file that does not fit whole is listed as far as it does
    val cut = files.getOrNull(blocks.size) ?: return header + blocks.joinToString("")
    val lines = block(server, cut, depth, roots).lineSequence().map { "$it\n" }
    val part = lines.fitting(TEXT_LIMIT - blocks.sumOf(String::length), length = String::length)
    val after = files.size - blocks.size - 1
    val notice =
        "Cut in `${roots.shown(cut)}`" + (if (after > 0) ", before ${counted(after, "more file")}" else "") +
            ": narrow `path`, or lower `depth`.\n"
    return header + notice + blocks.joinToString("") + part.joinToString("")
}

/** [file]'s declarations under its path, as a tree to [depth]. */
private fun block(
    server: XtcLanguageServer,
    file: File,
    depth: Int,
    roots: Roots,
): String {
    val symbols =
        server.textDocumentService
            .documentSymbol(DocumentSymbolParams(TextDocumentIdentifier(file.toURI().toString())))
            .answer()
            .mapNotNull { if (it.isRight) it.right else null }
    return buildString {
        append('\n').append(roots.shown(file)).append('\n')
        if (symbols.isEmpty()) {
            val uncompiled = server.uncompiled().let { it.unowned + it.duplicates.flatten() }
            append(
                if (file.toURI().toString() in uncompiled) {
                    "  Not outlined, as it is not compiled; $XTC_DIAGNOSTICS says why.\n"
                } else {
                    "  No declarations; $XTC_DIAGNOSTICS says whether it compiles.\n"
                },
            )
        }
        symbols.forEach { tree(it, 1, depth) }
    }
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

private const val DESCRIPTION =
    "Outlines Ecstasy sources: the declarations of a file, of the files under a folder (`path`), or of a module's " +
        "files (`module`, a name as $XTC_STATUS lists it), as a tree: each with its kind, its line (1-based), and a " +
        "method's return type and parameters or a property's type; $XTC_DESCRIBE gives its documentation. `depth` " +
        "bounds the tree; a declaration whose members it leaves " +
        "out says how many. The outline is of the files as they are on disk."

private object OutlineArguments : ToolArguments() {
    val path by text("A file or folder of the workspace, relative to a workspace folder or absolute.").optional()
    val module by text("A module's name, as $XTC_STATUS lists it, instead of path.").optional()
    val depth by integer(1..10, "How deep the tree goes; 3 is a module, its classes and their members.").default(3)
}
