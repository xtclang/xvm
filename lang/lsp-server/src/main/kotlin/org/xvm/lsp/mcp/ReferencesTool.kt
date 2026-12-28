package org.xvm.lsp.mcp

import org.eclipse.lsp4j.Location
import org.eclipse.lsp4j.SymbolKind
import org.xvm.lsp.adapter.xdk.Found
import org.xvm.lsp.server.QualifiedSymbol
import org.xvm.lsp.server.XtcLanguageServer

/**
 * `xtc_references`: the uses of the declaration that a handle names ([declarations]), in every module that compiles, by
 * file, each with its `line:column` and its source line. What could not be searched is named, where Find Usages would
 * answer with no uses at all. Overloads share a handle, so `at`, one of their `path:line`s, picks one; a list cut at
 * `limit` or at [TEXT_LIMIT] says what it left out.
 */
internal fun referencesTool(
    workspace: McpWorkspace,
    roots: Roots,
): McpTool =
    workspaceTool(XTC_REFERENCES, "Ecstasy references", DESCRIPTION, ReferencesArguments) { call ->
        val symbol = call[symbol]
        val at = call[at]
        val limit = call[limit]
        val detail = call[detail]
        val server = workspace.ready(call)
        server.withDeclarations(symbol, roots) { (named) ->
            val declaration = chosen(symbol, at, named, roots)
            val uses = server.uses(declaration.location.uri, declaration.location.range.start).answer()
            ToolResult.text(server.listing(declaration, uses, limit, detail, roots))
        }
    }

/** The one of [declarations], all named [symbol], that [at] picks, or the only one; a tool error lists their places. */
internal fun chosen(
    symbol: String,
    at: String?,
    declarations: List<QualifiedSymbol>,
    roots: Roots,
): QualifiedSymbol =
    at?.let { declarations.at(it, symbol, roots) }
        ?: declarations.singleOrNull()
        ?: throw ToolError(
            "${declarations.size} declarations are named `$symbol`, as overloads are; give `at`, one of these places:\n" +
                declarations.places(roots),
        )

/**
 * The [uses] of [declaration] by file, at most [limit] of them, under a header that counts them: each with its
 * line:column, and at full [detail] its source line; a cut list says what it left out. What may have more uses is named,
 * so that none found is not taken for none there, as is what is no use of a method.
 */
private fun XtcLanguageServer.listing(
    declaration: QualifiedSymbol,
    uses: Found<Location>,
    limit: Int,
    detail: Detail,
    roots: Roots,
    note: String = "",
    ofNone: String = "",
): String {
    val name = "`${declaration.qualifiedName}` (${roots.shown(declaration.location)})"
    val notSearched = notSearched(uses.unasked, roots)
    if (uses.items.isEmpty()) {
        val where = if (notSearched.isEmpty()) "" else " in the modules that compile"
        val unnamed = if (declaration.kind == SymbolKind.Method) "$NOT_BY_NAME\n" else ""
        return "No references to $name$where.\n$unnamed$notSearched".trimEnd()
    }
    val files =
        uses.items
            .groupBy { it.uri }
            .map { (uri, places) ->
                val ordered = places.sortedWith(compareBy({ it.range.start.line }, { it.range.start.character }))
                Uses(roots.shown(uri), uri, ordered)
            }.sortedWith(compareBy(Uses::path, Uses::uri))
    val header = "${counted(uses.items.size, "reference")} to $name in ${counted(files.size, "file")}.\n$notSearched"
    val listed =
        files
            .asSequence()
            .flatMap { file -> entries(file, detail).mapIndexed { index, entry -> Entry(file, entry, first = index == 0) } }
            .take(limit)
            .fitting(TEXT_LIMIT - header.length) { it.text.length + if (it.first) it.file.path.length + 4 else 2 }
    val counts = "Listed: ${listed.size} of ${uses.items.size}, by file."
    val notice =
        when {
            listed.size == uses.items.size -> ""
            listed.size == limit -> if (limit < LIMITS.last) "$counts Raise `limit` for more.\n" else "$counts\n"
            detail == Detail.FULL -> "$counts `detail` concise lists more, without their source lines.\n"
            else -> "$counts\n"
        }
    val blocks =
        listed.groupBy({ it.file }, { it.text }).map { (file, entries) ->
            when (detail) {
                Detail.FULL -> entries.joinToString("", prefix = "\n${file.path}\n")
                Detail.CONCISE -> entries.joinToString(", ", prefix = "  ${file.path}  ", postfix = "\n")
            }
        }
    return header + notice + blocks.joinToString("")
}

/** The uses in the file at [uri], which the tools show as [path], in the order of their [places]. */
private class Uses(
    val path: String,
    val uri: String,
    val places: List<Location>,
)

/** A use in [file], as [text] lists it; the [first] of its file comes with the file's path. */
private class Entry(
    val file: Uses,
    val text: String,
    val first: Boolean,
)

/** Each use in [file] as its line:column, and at full [detail] a line of its own, with its source line. */
private fun XtcLanguageServer.entries(
    file: Uses,
    detail: Detail,
): List<String> {
    val lines = if (detail == Detail.FULL) sourceLines(file.uri) else emptyList()
    return file.places.map { use ->
        val start = use.range.start
        val place = "${start.line + 1}:${start.character + 1}"
        val source = lines.getOrNull(start.line)?.let { "  ${it.trim().cut(SOURCE_LINE_LIMIT)}" }.orEmpty()
        if (detail == Detail.FULL) "  $place$source\n" else place
    }
}

/** What an answer without uses of a method says of what is not one. */
internal const val NOT_BY_NAME =
    "A call by an operator, or by the name of a method that it overrides, is not a reference to it, nor is its name in an import."

/** How many uses an answer may be asked to list at most. */
private val LIMITS = 1..1000

/** What an answer without uses of a method says of its calls that do not name it. */
internal const val NOT_BY_NAME = "A call by an operator, or by the name of a method that it overrides, is not a reference to it."

private const val DESCRIPTION =
    "Lists the uses of the Ecstasy declaration that `symbol` names, in the workspace's modules, by file: each with its " +
        "line:column (1-based) and its source line. Call it before changing a declaration. `symbol` is a qualified " +
        "name as $XTC_SEARCH lists it, `ecstasy:maps.Map.getOrDefault`, or any end of it after a dot or the colon. " +
        "Overloads share a name: `at`, a path:line as $XTC_SEARCH lists it, picks one. `limit` bounds how many it " +
        "lists; a cut list says what it left out. `detail` concise gives a file's uses on one line, " +
        "without their source lines. A reference names the declaration: a call by an operator, or by the name of a " +
        "method that it overrides, is not one, nor is a method's name in an import."

private object ReferencesArguments : SymbolArguments() {
    val limit by integer(LIMITS, "How many uses to list at most.").default(100)
    val detail by choice<Detail>(
        "full gives each use's source line; concise each file's uses on one line, as line:column.",
    ).default(Detail.FULL)
}
