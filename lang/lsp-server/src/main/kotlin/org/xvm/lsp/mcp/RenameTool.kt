package org.xvm.lsp.mcp

import org.eclipse.lsp4j.DocumentDiagnosticParams
import org.eclipse.lsp4j.RenameParams
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.TextDocumentItem
import org.xvm.lsp.adapter.xdk.XdkRename
import org.xvm.lsp.adapter.xdk.XdkSources
import org.xvm.lsp.server.XtcLanguageServer

/**
 * `xtc_rename`: renames the declaration that a handle names ([declarations]), and every use of it, as the language
 * server's Rename does, which the compiler proves keeps what every name means in the modules that can use it; a file or
 * folder named after what it renames moves too. It writes the files ([FileEdits]), and answers with a diff of what it
 * wrote, and the notes of what the rename leaves as it is: modules outside the workspace that may use the name, and
 * comments and strings that spell it.
 */
internal fun renameTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_RENAME, "Ecstasy rename", DESCRIPTION, RenameArguments, ToolHints.EDITS) { call ->
        val symbol = call[symbol]
        val at = call[at]
        val newName = call[newName]
        val detail = call[detail]
        if (!XdkRename.identifier(newName)) throw ToolError("`$newName` can't be a declaration's name.")
        // the declaration is looked up under the lock, as another tool's edit may move it while this call waits
        workspace.editing {
            val server = workspace.ready(call)
            val known = workspace.known()
            val declaration = chosen(symbol, at, server.declarations(symbol, roots).items, roots)
            val uri = declaration.location.uri
            val named = "`${declaration.qualifiedName}` (${roots.shown(declaration.location)})"
            val file =
                XdkSources.file(uri)?.takeIf(roots::holds)
                    ?: throw ToolError("$named is not in the workspace folders; $XTC_RENAME renames only the workspace's declarations.")
            val text = roots.read(file)
            val position = declaration.location.range.start
            call.progress(1.0, message = "The compiler proves the rename")
            val proved =
                server.withOpen(uri, text) {
                    provedRename(RenameParams(TextDocumentIdentifier(uri), position, newName)).answer()
                } ?: throw ToolError(
                    "The language server refuses to rename $named to `$newName`, as it can't prove that every name keeps its " +
                        "meaning: the new name, or its file, may be taken, a library may declare the member too, or the file " +
                        "is in none of the modules that $XTC_STATUS lists.",
                )
            val proposal = proved.proposal
            // the workspace discovers its modules, so no rename should change the ones that settings name
            if (proposal.graph != null) {
                throw ToolError("Renaming $named changes the source modules that the editor's settings name, which $XTC_RENAME can't.")
            }
            val edits = workspace.edits(proposal.edit, roots, "Call $XTC_RENAME again.", proposal.textHashes)
            if (edits.isEmpty) return@editing ToolResult.text("Renaming $named to `$newName` changes nothing.")
            workspace.write(edits, roots, known)
            val notes =
                listOfNotNull(
                    proposal.scope?.let { scope ->
                        val names = scope.modules.map { it.name }
                        val listed = names.take(MODULES_NAMED).joinToString() + if (names.size > MODULES_NAMED) ", …" else ""
                        "The compiler proved it over ${counted(names.size, "module")}: $listed."
                    },
                    proved.compiler.outsideUses
                        .takeIf { it.isNotEmpty() }
                        ?.let { server.presentation.outsideUses("rename", it) },
                    proved.compiler.unchangedSpellings,
                )
            ToolResult.text(edits.answer("Renamed $named to `$newName`: ${edits.counts()}.", notes, detail, roots))
        }
    }

/**
 * [action]'s answer, asked of the server with the document at [uri] open in it with [text], its file's, once the server
 * has compiled its module, as an editor has open the document in which its user renames: a rename's proof starts from the
 * compile of the document's module, which a document that is not open does not have. The document is closed again after
 * [action], unless an editor opened it meanwhile, and the server reads its file from the disk again. An editor's own open
 * document serves, when it has one.
 */
private fun <T> XtcLanguageServer.withOpen(
    uri: String,
    text: String,
    action: XtcLanguageServer.() -> T,
): T {
    if (!openDocument(TextDocumentItem(uri, LANGUAGE, TOOL_VERSION, text))) return action()
    try {
        // the document's diagnostics come once its module has compiled
        textDocumentService.diagnostic(DocumentDiagnosticParams(TextDocumentIdentifier(uri))).answer()
        return action()
    } finally {
        closeDocument(uri, TOOL_VERSION)
    }
}

/** The language of Ecstasy's documents, as the editors open them. */
private const val LANGUAGE = "xtc"

/** The version of a document that a tool opened, which no editor's has: theirs count up from 0 or 1. */
private const val TOOL_VERSION = -1

/** How many of the modules that the compiler proved a rename over its answer names. */
private const val MODULES_NAMED = 10

private const val DESCRIPTION =
    "Renames an Ecstasy declaration and every use of it in the workspace's modules, and writes the files that it " +
        "changes; a file or folder named after a renamed module, package or type moves too. The compiler proves first that " +
        "the rename keeps what every name means, in every module of the workspace that can use the declaration, and " +
        "refuses one that it can't prove, naming the modules that do not compile or what may be in the way. `symbol` is a qualified " +
        "name as $XTC_SEARCH lists it, or an end of it; `at`, a path:line, picks one of overloads that share it. " +
        "Answers with a diff of what it wrote, and notes of what the rename leaves as it is: modules outside the " +
        "workspace that may use the name, and comments and strings that spell it. Call $XTC_REFERENCES first to see " +
        "the uses. `detail` concise gives the numbers of each file's changed lines instead of the diff."

private object RenameArguments : SymbolArguments() {
    val newName by text("The declaration's new name: a name alone, not qualified.")
    val detail by choice<Detail>(DIFF_DETAIL).default(Detail.FULL)
}
