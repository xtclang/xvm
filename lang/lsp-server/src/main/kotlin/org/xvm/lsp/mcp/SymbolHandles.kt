package org.xvm.lsp.mcp

import org.eclipse.lsp4j.Position
import org.xvm.lsp.protocol.QualifiedSymbol
import org.xvm.lsp.protocol.SymbolsParams
import org.xvm.lsp.server.XtcLanguageServer
import java.io.File

/**
 * The declarations that [symbol], a handle as `xtc_search` lists it, names exactly (`xtc/symbols` with `exact`): its
 * qualified name, `ecstasy:maps.Map.getOrDefault`, or any end of it that starts after a dot or the module's colon, as
 * `Map.getOrDefault`. Overloads share a handle, so there may be several. None is a [ToolError] that names the
 * declarations closest to it, which the model may have meant.
 */
internal fun XtcLanguageServer.declarations(symbol: String): List<QualifiedSymbol> {
    val named = symbols(SymbolsParams(symbol, exact = true)).answer()
    if (named.isNotEmpty()) return named
    // the handle's last part finds near matches when its qualifier names nothing
    val near =
        symbols(SymbolsParams(symbol))
            .answer()
            .ifEmpty { symbols(SymbolsParams(symbol.split('.', ':').last())).answer() }
            .map { it.qualifiedName }
            .distinct()
            .take(NEAR_MATCHES)
    throw ToolError(
        "No declaration is named `$symbol`" +
            (if (near.isEmpty()) "." else "; near matches: ${near.joinToString { "`$it`" }}.") +
            " $XTC_SEARCH finds declarations by name, and lists each by the name that `symbol` takes.",
    )
}

/** The lines of the document at [uri] that the server's answers are of, none after its last line break, or none when it can't be read. */
internal fun XtcLanguageServer.sourceLines(uri: String): List<String> = sourceText(uri)?.reader()?.readLines().orEmpty()

/** The URI of [file], a canonical one, as an editor that has it open spells it, whose text the server then answers for. */
internal fun XtcLanguageServer.uri(file: File): String = openFiles()[file]?.uri ?: file.toURI().toString()

/** Where [name] is written first, at or after [start], within a few lines; [start] itself when it is not found. */
internal fun namePosition(
    lines: List<String>,
    start: Position,
    name: String,
): Position {
    val word = Regex("(?<![\\w$])${Regex.escape(name)}(?![\\w$])")
    for (line in start.line until minOf(lines.size, start.line + NAME_LINES)) {
        val from = if (line == start.line) start.character else 0
        word.find(lines[line], from)?.let { return Position(line, it.range.first) }
    }
    return start
}

/** How many lines after a declaration's start its name is looked for. */
private const val NAME_LINES = 5

/** How many near matches a handle that names nothing lists. */
private const val NEAR_MATCHES = 5
