package org.xvm.lsp.protocol

import org.eclipse.lsp4j.Location
import org.eclipse.lsp4j.SymbolKind

/**
 * What `xtc/symbols` asks for: the declarations of the workspace and its libraries that [query] asks for, as Go to
 * Symbol matches it; with [exact], only those that it names exactly ([QualifiedSymbol.qualifiedName]).
 */
data class SymbolsParams(
    val query: String,
    val exact: Boolean = false,
)

/**
 * A declaration that `xtc/symbols` finds: its [name] and [kind], where it is declared ([location]), what it is in
 * ([containerName], as Go to Symbol shows it), and whether a library declares it rather than the workspace
 * ([library]). [qualifiedName] names it with what it is in, `ecstasy:maps.Map.getOrDefault`: the module's unqualified
 * name, a colon, then the packages, types, properties and methods, dotted. An exact query names it by that name or by
 * any end of it that starts after a dot or the colon, as `Map.getOrDefault` and `getOrDefault` do; overloads share it.
 */
data class QualifiedSymbol(
    val name: String,
    val qualifiedName: String,
    val kind: SymbolKind,
    val location: Location,
    val containerName: String? = null,
    val library: Boolean = false,
)
