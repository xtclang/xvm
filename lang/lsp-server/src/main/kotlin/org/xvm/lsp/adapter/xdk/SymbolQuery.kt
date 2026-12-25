package org.xvm.lsp.adapter.xdk

// TODO LSP4IJ: UP113 — IntelliJ keeps only the results whose files' paths a qualified query matches
// (redhat-developer/lsp4ij#2843). Once a release matches the symbol's container, say so below.

/**
 * What Go to Symbol asks for, as it is typed: a name, which a declaration's name contains, ignoring case; or a qualified
 * name, as Eights.reshuffle, or in the form that a symbol's container is shown in, as cardGame:Eights.reshuffle, whose
 * last part the declaration's name contains, and each part before it, in order, the name of a declaration that it is
 * in, ignoring case. IntelliJ's Go to Symbol sends the qualified name as it is typed, and then itself keeps those
 * results whose files' paths the qualifier matches.
 */
internal class SymbolQuery(
    private val text: String,
) {
    private val parts = text.split('.', ':')

    private val qualifier = parts.dropLast(1)

    /** The name that this asks for: all of the query, or its last part when it is qualified. */
    val name = parts.last()

    /**
     * Whether the declaration [declared] is what this asks for. Only a qualified query asks for [containers]: the names
     * of the declarations that it is in, outermost first.
     */
    fun matches(
        declared: String,
        containers: () -> List<String>,
    ): Boolean =
        declared.contains(text, ignoreCase = true) ||
            (qualifier.isNotEmpty() && declared.contains(name, ignoreCase = true) && within(containers()))

    /** Whether the qualifier's parts are in [containers], in order. */
    private fun within(containers: List<String>): Boolean =
        qualifier.fold(0) { from, part ->
            if (from < 0) {
                from
            } else {
                containers.drop(from).indexOfFirst { it.contains(part, ignoreCase = true) }.let { if (it < 0) -1 else from + it + 1 }
            }
        } >= 0
}
