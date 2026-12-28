package org.xvm.lsp.mcp

import org.xvm.lsp.adapter.xdk.Found
import org.xvm.lsp.server.QualifiedSymbol
import org.xvm.lsp.server.XtcLanguageServer
import java.io.File

/** The arguments of a tool that takes a declaration by its handle ([declarations]). */
internal abstract class SymbolArguments(
    symbol: String =
        "A qualified name as $XTC_SEARCH lists it, such as ecstasy:maps.Map.getOrDefault, or an end of it, such as Map.getOrDefault.",
) : ToolArguments() {
    val symbol by text(symbol)
    val at by text("The path:line of the declaration, as $XTC_SEARCH lists it, when several share the name.").optional()
}

/**
 * The declarations that [symbol], a handle as `xtc_search` lists it, names exactly ([XtcLanguageServer.symbols] with
 * `exact`): its qualified name, `ecstasy:maps.Map.getOrDefault`, or any end of it that starts after a dot or the
 * module's colon, as `Map.getOrDefault`. Overloads share a handle, so there may be several. None is a [ToolError] that
 * names the declarations closest to it, which the model may have meant, and what could not be searched ([notSearched]).
 */
internal fun XtcLanguageServer.declarations(
    symbol: String,
    roots: Roots,
): Found<QualifiedSymbol> {
    checkCompiled()
    val named = symbols(symbol, exact = true).answer()
    if (named.items.isNotEmpty()) return named
    // the handle's last part finds near matches when its qualifier names nothing
    val near =
        symbols(symbol)
            .answer()
            .items
            .ifEmpty { symbols(symbol.split('.', ':').last()).answer().items }
            .map { it.qualifiedName }
            .distinct()
            .take(NEAR_MATCHES)
    throw ToolError(
        "No declaration${if (named.unasked.isEmpty()) "" else " that could be searched"} is named `$symbol`" +
            (if (near.isEmpty()) "." else "; near matches: ${near.joinToString { "`$it`" }}.") +
            " $XTC_SEARCH finds declarations by name, and lists each by the name that `symbol` takes." +
            notSearched(named.unasked, roots).let { if (it.isEmpty()) "" else "\n$it".trimEnd() },
    )
}

/**
 * What [use] makes of the [declarations] that [symbol] names, which must be the same once it is done: a change while it
 * asks about their places may have moved another declaration to one of them, and then the call starts again ([Overtaken]).
 */
internal fun <T> XtcLanguageServer.withDeclarations(
    symbol: String,
    roots: Roots,
    use: (Found<QualifiedSymbol>) -> T,
): T {
    val named = declarations(symbol, roots)
    return use(named).also { if (declarations(symbol, roots) != named) throw Overtaken("The workspace changed") }
}

/**
 * The one of these declarations, all named [symbol], that [at] picks, a `path:line` as [roots] shows it; a tool error
 * lists their places.
 */
internal fun List<QualifiedSymbol>.at(
    at: String,
    symbol: String,
    roots: Roots,
): QualifiedSymbol =
    singleOrNull { roots.shown(it.location) == at }
        ?: throw ToolError("No declaration named `$symbol` is at `$at`; those named so are at:\n${places(roots)}")

/** Where these declarations are, one a line, at most [PLACE_LIMIT] of them. */
internal fun List<QualifiedSymbol>.places(roots: Roots): String {
    val more = if (size > PLACE_LIMIT) "\n  and ${size - PLACE_LIMIT} more; a longer qualified name leaves some out" else ""
    return take(PLACE_LIMIT).joinToString("\n") { "  ${it.qualifiedName}  ${roots.shown(it.location)}" } + more
}

/**
 * The lines of the document at [uri] that the server's answers are of, none after its last line break, or none when it
 * can't be read.
 */
internal fun XtcLanguageServer.sourceLines(uri: String): List<String> = sourceText(uri)?.reader()?.readLines().orEmpty()

/** The URI of [file], a canonical one, as an editor that has it open spells it, whose text the server then answers for. */
internal fun XtcLanguageServer.uri(file: File): String = openFiles()[file]?.uri ?: file.toURI().toString()

/** How many near matches a handle that names nothing lists. */
private const val NEAR_MATCHES = 5

/** How many places of declarations that share a name are listed. */
private const val PLACE_LIMIT = 50
