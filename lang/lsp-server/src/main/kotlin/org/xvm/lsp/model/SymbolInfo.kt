package org.xvm.lsp.model

/** Immutable symbol information extracted from compiled Ecstasy. */
data class SymbolInfo(
    val name: String,
    /**
     * The declaration's name with the names of the declarations that it is in, as [qualified] writes them ([within]),
     * where the search that found it knows them; otherwise its name, as in a document's outline, whose symbols nest. A
     * name to show, not one that an import can write: an import takes dots only.
     */
    val qualifiedName: String,
    val kind: SymbolKind,
    val location: Location,
    val documentation: String? = null,
    /**
     * What a document's outline shows beside the name: a method's return types and parameters, a property's type. Null
     * for any other, and for the tree-sitter backend's symbols; the mock backend's has the name in it too.
     */
    val typeSignature: String? = null,
    val children: List<SymbolInfo> = emptyList(),
    /**
     * The qualified name of the declaration that this one is in, as [qualified] writes it ([within]), which a client can
     * show beside the name in Go to Symbol. Null for one in no other, and where the search that found it doesn't know:
     * a document's outline, whose symbols nest instead, and the tree-sitter backend's symbols.
     */
    val containerName: String? = null,
) {
    enum class SymbolKind {
        MODULE,
        PACKAGE,
        CLASS,
        INTERFACE,
        ENUM,
        MIXIN,
        SERVICE,
        CONST,
        METHOD,
        PROPERTY,
        PARAMETER,
        TYPE_PARAMETER,
        CONSTRUCTOR,
        ;

        companion object
    }

    companion object {
        /** A declaration named [name], in [module], in the declarations named [containers] there ([within]). */
        fun of(
            name: String,
            kind: SymbolKind,
            location: Location,
            module: String? = null,
            containers: List<String> = emptyList(),
        ): SymbolInfo = SymbolInfo(name, name, kind, location).within(module, containers)

        /**
         * A qualified name of what is at [path] in [module], in the module-colon form that the compiler gives a module's
         * packages and types: the module's unqualified name, a colon, then the path, dotted, as `ecstasy:maps.Map`. The
         * module's unqualified name alone for an empty path, the dotted path alone without a module, and null when there
         * is neither. Unlike the compiler, this never shortens a class that every module imports (`Map`), and it dots the
         * members of a property or a method, where the compiler writes `#`.
         */
        internal fun qualified(
            module: String?,
            path: List<String>,
        ): String? {
            val dotted = path.joinToString(".")
            return when {
                module == null -> dotted.ifEmpty { null }
                path.isEmpty() -> module.substringBefore('.')
                else -> "${module.substringBefore('.')}:$dotted"
            }
        }
    }

    /**
     * Whether [name] names this declaration exactly: its [qualifiedName], or an end of it that starts after a dot or the
     * module's colon, as `Map.getOrDefault` and `getOrDefault` name `ecstasy:maps.Map.getOrDefault`.
     */
    fun isNamed(name: String): Boolean = qualifiedName == name || qualifiedName.endsWith(".$name") || qualifiedName.endsWith(":$name")

    /**
     * This declaration in [module], when it is known, in the declarations named [containers] there, outermost first: its
     * [qualifiedName] and [containerName] are as [qualified] writes them.
     */
    fun within(
        module: String?,
        containers: List<String>,
    ): SymbolInfo = copy(qualifiedName = qualified(module, containers + name) ?: name, containerName = qualified(module, containers))
}
