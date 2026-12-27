package org.xvm.lsp.server

import org.eclipse.lsp4j.Location
import org.eclipse.lsp4j.SymbolKind

/**
 * A declaration that [XtcLanguageServer.symbols] finds: its [name] and [kind], where it is declared ([location]), and
 * whether a library declares it rather than the workspace ([library]). [qualifiedName] names it with what it is in,
 * `ecstasy:maps.Map.getOrDefault`: the module's unqualified name, a colon, then the packages, types, properties and
 * methods, dotted. An exact query names it by that name or by any end of it that starts after a dot or the colon, as
 * `Map.getOrDefault` and `getOrDefault` do; overloads share it.
 */
internal data class QualifiedSymbol(
    val name: String,
    val qualifiedName: String,
    val kind: SymbolKind,
    val location: Location,
    val library: Boolean,
)
