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
            val ofNone = if (declaration.kind == SymbolKind.Method) "$NOT_BY_NAME\n" else ""
            ToolResult.text(server.locationListing(declaration, uses, "reference", "to", limit, detail, roots, ofNone))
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
 * The [found] places of [declaration], what the language server found of it, by file, at most [limit] of them, under a
 * header that counts them as [noun]s [relation] it, as "2 references to `Good:answer`": each with its line:column, and at
 * full [detail] its source line; a cut list says what it left out. What may have more is named, so that none found is not
 * taken for none there. [ofNone] is a line for an answer that has none.
 */
internal fun XtcLanguageServer.locationListing(
    declaration: QualifiedSymbol,
    found: Found<Location>,
    noun: String,
    relation: String,
    limit: Int,
    detail: Detail,
    roots: Roots,
    ofNone: String = "",
): String {
    val name = "`${declaration.qualifiedName}` (${roots.shown(declaration.location)})"
    val notSearched = notSearched(found.unasked, roots)
    if (found.items.isEmpty()) {
        val where = if (notSearched.isEmpty()) "" else " in the modules that compile"
        return "No ${noun}s $relation $name$where.\n$ofNone$notSearched".trimEnd()
    }
    val files =
        found.items
            .groupBy { it.uri }
            .map { (uri, places) ->
                val ordered = places.sortedWith(compareBy({ it.range.start.line }, { it.range.start.character }))
                FilePlaces(roots.shown(uri), uri, ordered)
            }.sortedWith(compareBy(FilePlaces::path, FilePlaces::uri))
    val header = "${counted(found.items.size, noun)} $relation $name in ${counted(files.size, "file")}.\n$notSearched"
    val listed =
        files
            .asSequence()
            .flatMap { file -> entries(file, detail).mapIndexed { index, entry -> Entry(file, entry, first = index == 0) } }
            .take(limit)
            .fitting(TEXT_LIMIT - header.length) { it.text.length + if (it.first) it.file.path.length + 4 else 2 }
    val counts = "Listed: ${listed.size} of ${found.items.size}, by file."
    val notice =
        when {
            listed.size == found.items.size -> ""
            listed.size == limit -> if (limit < LISTED.last) "$counts Raise `limit` for more.\n" else "$counts\n"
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

/** What was found in the file at [uri], which the tools show as [path], in the order of their [places]. */
private class FilePlaces(
    val path: String,
    val uri: String,
    val places: List<Location>,
)

/** A place in [file], as [text] lists it; the [first] of its file comes with the file's path. */
private class Entry(
    val file: FilePlaces,
    val text: String,
    val first: Boolean,
)

/** Each place in [file] as its line:column, and at full [detail] a line of its own, with its source line. */
private fun XtcLanguageServer.entries(
    file: FilePlaces,
    detail: Detail,
): List<String> {
    val lines = if (detail == Detail.FULL) sourceLines(file.uri) else emptyList()
    return file.places.map { found ->
        val start = found.range.start
        val place = "${start.line + 1}:${start.character + 1}"
        val source = lines.getOrNull(start.line)?.let { "  ${it.trim().cut(SOURCE_LINE_LIMIT)}" }.orEmpty()
        if (detail == Detail.FULL) "  $place$source\n" else place
    }
}

/** What an answer without uses of a method says of what is not one. */
internal const val NOT_BY_NAME =
    "A call by an operator, or by the name of a method that it overrides, is not a reference to it, nor is its name in an import."

/** How many places an answer may be asked to list at most. */
internal val LISTED = 1..1000

private const val DESCRIPTION =
    "Lists the uses of the Ecstasy declaration that `symbol` names, in the workspace's modules, by file: each with its " +
        "line:column (1-based) and its source line. Call it before changing a declaration. `symbol` is a qualified " +
        "name as $XTC_SEARCH lists it, `ecstasy:maps.Map.getOrDefault`, or any end of it after a dot or the colon. " +
        "Overloads share a name: `at`, a path:line as $XTC_SEARCH lists it, picks one. `limit` bounds how many it " +
        "lists; a cut list says what it left out. `detail` concise gives a file's uses on one line, " +
        "without their source lines. A reference names the declaration: a call by an operator, or by the name of a " +
        "method that it overrides, is not one, nor is a method's name in an import."

private object ReferencesArguments : SymbolArguments() {
    val limit by integer(LISTED, "How many uses to list at most.").default(100)
    val detail by choice<Detail>(
        "full gives each use's source line; concise each file's uses on one line, as line:column.",
    ).default(Detail.FULL)
}
