package org.xvm.lsp.mcp

import org.xvm.lsp.protocol.QualifiedSymbol
import org.xvm.lsp.protocol.SymbolsParams
import org.xvm.lsp.server.XtcLanguageServer

/**
 * The declarations that [symbol], a handle as `xtc_search` lists it, names exactly (`xtc/symbols` with `exact`): its
 * qualified name, `ecstasy:maps.Map.getOrDefault`, or any end of it that starts after a dot or the module's colon, as
 * `Map.getOrDefault`. Overloads share a handle, so there may be several. None is a [ToolError] that names the
 * declarations closest to it, which the model may have meant.
 */
internal fun XtcLanguageServer.declarations(symbol: String): List<QualifiedSymbol> {
    val named = symbols(SymbolsParams(symbol, exact = true)).get()
    if (named.isNotEmpty()) return named
    // the handle's last part finds near matches when its qualifier names nothing
    val near =
        symbols(SymbolsParams(symbol))
            .get()
            .ifEmpty { symbols(SymbolsParams(symbol.split('.', ':').last())).get() }
            .map { it.qualifiedName }
            .distinct()
            .take(NEAR_MATCHES)
    throw ToolError(
        "No declaration is named `$symbol`" +
            (if (near.isEmpty()) "." else "; near matches: ${near.joinToString { "`$it`" }}.") +
            " xtc_search finds declarations by name, and lists each by the name that `symbol` takes.",
    )
}

/** How many near matches a handle that names nothing lists. */
private const val NEAR_MATCHES = 5
