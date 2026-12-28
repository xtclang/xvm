package org.xvm.lsp.mcp

import org.eclipse.lsp4j.ImplementationParams
import org.eclipse.lsp4j.Location
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.xvm.lsp.adapter.xdk.Found

/**
 * `xtc_implementations`: what implements the declaration that a handle names ([declarations]), as the language
 * server's Go to Implementation finds it at its name: the methods that implement or override a method, and the types
 * that implement an interface or extend a class, by file, as `xtc_references` lists uses ([locationListing]). The
 * declaration itself, which the server gives for one that is concrete, is left out.
 */
internal fun implementationsTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_IMPLEMENTATIONS, "Ecstasy implementations", DESCRIPTION, ImplementationsArguments) { call ->
        val symbol = call[symbol]
        val at = call[at]
        val limit = call[limit]
        val detail = call[detail]
        val server = workspace.ready(call)
        server.withDeclarations(symbol, roots) { named ->
            val declaration = chosen(symbol, at, named.items, roots)
            val place = ImplementationParams(TextDocumentIdentifier(declaration.location.uri), declaration.location.range.start)
            val found = server.textDocumentService.implementation(place).answer()
            // a concrete declaration is its own implementation, where an editor's Go to Implementation lands
            val implementations =
                (found?.left ?: found?.right.orEmpty().map { Location(it.targetUri, it.targetSelectionRange) })
                    .filterNot { it.uri == declaration.location.uri && it.range.start == declaration.location.range.start }
            ToolResult.text(
                server.locationListing(declaration, Found(implementations, named.unasked), "implementation", "of", limit, detail, roots),
            )
        }
    }

private const val DESCRIPTION =
    "Lists what implements the Ecstasy declaration that `symbol` names, a library's too, in the workspace's modules, by file: the " +
        "methods that implement or override a method, and the types that implement an interface or extend a class, " +
        "each with its line:column (1-based) and its source line. `symbol` is a qualified name as $XTC_SEARCH lists " +
        "it, or any end of it after a dot or the colon; overloads share a name, and `at`, a path:line, picks one. " +
        "`limit` bounds how many it lists. `detail` concise gives a file's on one line."

private object ImplementationsArguments : SymbolArguments() {
    val limit by integer(1..1000, "How many implementations to list at most.").default(100)
    val detail by choice<Detail>(
        "full gives each one's source line; concise each file's on one line, as line:column.",
    ).default(Detail.FULL)
}
