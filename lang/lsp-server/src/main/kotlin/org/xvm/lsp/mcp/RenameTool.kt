package org.xvm.lsp.mcp

import org.eclipse.lsp4j.RenameParams
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.xvm.lsp.adapter.xdk.XdkSources

/**
 * `xtc_rename`: renames the declaration that a handle names ([declarations]), and every use of it, as the language
 * server's Rename does, which the compiler proves keeps what every name means in the modules that can use it; a file or
 * folder named after what it renames moves too. It writes the files ([FileEdits], where writing them rather than
 * answering with the edits is a design choice), and answers with a diff of what it wrote, and the notes of what the
 * rename leaves as it is: modules outside the workspace that may use the name, and comments and strings that spell it.
 */
internal fun renameTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_RENAME, "Ecstasy rename", DESCRIPTION, SCHEMA, ToolHints.EDITS) { call ->
        val arguments = call.arguments
        val symbol = arguments.text("symbol")
        val at = arguments.string("at")
        val newName = arguments.text("newName")
        val detail = arguments.detail()
        val server = workspace.ready(call)
        val declaration = chosen(symbol, at, server.declarations(symbol, roots).items, roots)
        val uri = declaration.location.uri
        val named = "`${declaration.qualifiedName}` (${roots.shown(declaration.location)})"
        val file =
            XdkSources.file(uri)?.takeIf(roots::holds)
                ?: throw ToolError("$named is not in the workspace folders; $XTC_RENAME renames only the workspace's declarations.")
        workspace.editing {
            val text = roots.read(file)
            val position = declaration.location.range.start
            call.progress(1.0, message = "The compiler proves the rename")
            val proved =
                workspace.withOpen(server, uri, text) {
                    server.provedRename(RenameParams(TextDocumentIdentifier(uri), position, newName)).answer()
                } ?: throw ToolError(
                    "The language server refuses to rename $named to `$newName`: it would change what another name means, or " +
                        "the file is in none of the modules that $XTC_STATUS lists.",
                )
            val proposal = proved.proposal
            // the MCP server's workspace discovers its modules, which no setting of an editor names, as a rename may change
            if (proposal.graph != null) {
                throw ToolError("Renaming $named changes the source modules that the editor's settings name, which $XTC_RENAME can't.")
            }
            val edits = workspace.edits(proposal.edit, roots, "Call $XTC_RENAME again.", proposal.textHashes)
            if (edits.isEmpty) return@editing ToolResult.text("Renaming $named to `$newName` changes nothing.")
            workspace.write(edits, roots)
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

/** How many of the modules that the compiler proved a rename over its answer names. */
private const val MODULES_NAMED = 10

private const val DESCRIPTION =
    "Renames an Ecstasy declaration and every use of it in the workspace's modules, and writes the files that it " +
        "changes; a file or folder named after a renamed type or package moves too. The compiler proves first that " +
        "the rename keeps what every name means, in every module of the workspace that can use the declaration, and " +
        "refuses one that it can't prove, as while a module does not compile, saying why. `symbol` is a qualified " +
        "name as $XTC_SEARCH lists it, or an end of it; `at`, a path:line, picks one of overloads that share it. " +
        "Answers with a diff of what it wrote, and notes of what the rename leaves as it is: modules outside the " +
        "workspace that may use the name, and comments and strings that spell it. Call $XTC_REFERENCES first to see " +
        "the uses. `detail` concise gives each file's changed lines instead of the diff."

private val SCHEMA =
    """
    {
      "type": "object",
      "properties": {
        "symbol": {
          "type": "string",
          "minLength": 1,
          "description": "A qualified name as $XTC_SEARCH lists it, such as Shapes:Circle.radius, or an end of it."
        },
        "at": {
          "type": "string",
          "description": "The path:line of the declaration, as $XTC_SEARCH lists it, when several share the name."
        },
        "newName": {
          "type": "string",
          "minLength": 1,
          "description": "The declaration's new name: a name alone, not qualified."
        },
        "detail": {
          "type": "string",
          "enum": ["concise", "full"],
          "description": "full, the default, gives the diff of each file; concise each file's changed lines."
        }
      },
      "required": ["symbol", "newName"],
      "additionalProperties": false
    }
    """.trimIndent()
