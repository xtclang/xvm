package org.xvm.lsp.treesitter

import io.github.treesitter.jtreesitter.Language
import io.github.treesitter.jtreesitter.Query
import io.github.treesitter.jtreesitter.QueryCursor
import org.slf4j.LoggerFactory
import org.xvm.lsp.model.Location
import org.xvm.lsp.model.SymbolInfo
import org.xvm.lsp.model.SymbolInfo.SymbolKind
import java.io.Closeable

/**
 * Query engine for extracting information from Ecstasy syntax trees.
 *
 * Uses Tree-sitter queries to find declarations, references, and other language constructs in
 * parsed source code.
 */
@Suppress("LoggingSimilarMessage")
class XtcQueryEngine(
    language: Language,
) : Closeable {
    private val logger = LoggerFactory.getLogger(XtcQueryEngine::class.java)

    private val allDeclarationsQuery: Query = Query(language, XtcQueries.allDeclarations)
    private val methodDeclarationsQuery: Query = Query(language, XtcQueries.methodDeclarations)
    private val identifiersQuery: Query = Query(language, XtcQueries.identifiers)
    private val importsQuery: Query = Query(language, XtcQueries.imports)
    private val commentsAndStringsQuery: Query = Query(language, XtcQueries.commentsAndStrings)

    /** Find all declarations in the tree for document symbols. */
    fun findAllDeclarations(
        tree: XtcTree,
        uri: String,
    ): List<SymbolInfo> {
        logger.info("findAllDeclarations: uri={}", uri.substringAfterLast('/'))
        return buildList {
            executeQuery("allDeclarations", allDeclarationsQuery, tree) { captures ->
                // Use the name-capture's location (the identifier itself) so cmd-click lands
                // on the declaration's name -- not on the leading /** doc comment */ when one
                // is present. The outer declaration node spans the whole declaration including
                // its doc-comment prefix.
                val nameNode = captures["name"] ?: return@executeQuery
                val kind =
                    captures.keys.firstNotNullOfOrNull { captureKind[it] } ?: return@executeQuery
                add(nameNode.toSymbolInfo(nameNode.text, kind, uri))
            }
        }.also { symbols ->
            logger.info("findAllDeclarations -> {} symbols", symbols.size)
            if (logger.isDebugEnabled && symbols.isNotEmpty()) {
                symbols.forEach { s ->
                    logger.debug(
                        "  {} '{}' at {}:{}:{}",
                        s.kind,
                        s.name,
                        s.location.uri.substringAfterLast('/'),
                        s.location.startLine + 1,
                        s.location.startColumn + 1,
                    )
                }
            }
        }
    }

    /** Find all method declarations. */
    fun findMethodDeclarations(
        tree: XtcTree,
        uri: String,
    ): List<SymbolInfo> {
        logger.info("findMethodDeclarations: uri={}", uri.substringAfterLast('/'))
        return buildList {
            executeQuery("methodDeclarations", methodDeclarationsQuery, tree) { captures ->
                val nameNode = captures["name"] ?: return@executeQuery
                add(nameNode.toSymbolInfo(nameNode.text, SymbolKind.METHOD, uri))
            }
        }.also { methods ->
            logger.info("findMethodDeclarations -> {} methods", methods.size)
            if (methods.isNotEmpty()) {
                methods.forEach { m ->
                    logger.info(
                        "  '{}' at {}:{}:{}",
                        m.name,
                        m.location.uri.substringAfterLast('/'),
                        m.location.startLine + 1,
                        m.location.startColumn + 1,
                    )
                }
            }
        }
    }

    /** Find all identifiers with a given name (for find references). */
    fun findAllIdentifiers(
        tree: XtcTree,
        name: String,
        uri: String,
    ): List<Location> {
        logger.info("findAllIdentifiers: name='{}', uri={}", name, uri.substringAfterLast('/'))
        return buildList {
            executeQuery("identifiers", identifiersQuery, tree) { captures ->
                val id = captures["id"] ?: return@executeQuery
                if (id.text == name) {
                    add(id.toLocation(uri))
                }
            }
        }.also { matches ->
            logger.info("findAllIdentifiers '{}' -> {} match(es)", name, matches.size)
            if (matches.isNotEmpty()) {
                matches.forEach { loc ->
                    logger.info(
                        "  {}:{}:{}",
                        loc.uri.substringAfterLast('/'),
                        loc.startLine + 1,
                        loc.startColumn + 1,
                    )
                }
            }
        }
    }

    private fun XtcNode.toLocation(uri: String) =
        Location(
            uri = uri,
            startLine = startLine,
            startColumn = startColumn,
            endLine = endLine,
            endColumn = endColumn,
        )

    /**
     * Resolve a name reference at the given cursor position to the nearest in-scope declaration.
     *
     * Walks the AST upward from the cursor and, for each enclosing scope, asks whether that scope
     * declares anything matching the requested name:
     * - A `block` (function body, control-flow body) contributes local variables declared *before*
     *   the cursor position, an `assert`'s conditional declarations among them. Forward references
     *   are not allowed for locals.
     * - A statement or lambda that binds names for the code inside it contributes them ([bindings]).
     * - A `method_declaration` / `function_declaration` contributes its parameters.
     * - A `class_body` / `module_body` / `package_body` / `interface_body` / `enum_body` /
     *   `mixin_body` / `service_body` / `const_body` contributes its declared members (properties,
     *   methods, getters, nested types). Class/module members are visible throughout the body, so
     *   no before-cursor restriction applies.
     *
     * The first matching declaration in the enclosing chain wins, modeling shadowing. The returned
     * [Location] points at the declaration's `name` field (the identifier), so cmd-click lands on
     * the name itself rather than the head of the statement.
     *
     * Returns `null` if no enclosing scope declares the name. Callers should then consult the
     * workspace symbol index for a cross-file fallback.
     */
    fun resolveByNameInScope(
        tree: XtcTree,
        line: Int,
        column: Int,
        name: String,
        uri: String,
    ): Location? {
        val cursor = tree.nodeAt(line, column) ?: return null
        var current: XtcNode? = cursor
        while (current != null) {
            val match =
                when (current.type) {
                    "block" -> {
                        blockLocals(current, line, column).firstOrNull { it.text == name }
                    }

                    in bindingScopes -> {
                        bindings(current).firstOrNull { it.text == name }
                    }

                    "method_declaration",
                    "function_declaration",
                    "constructor_declaration",
                    -> findParameterInMethod(current, name)

                    "class_body",
                    "module_body",
                    "package_body",
                    "interface_body",
                    "enum_body",
                    "mixin_body",
                    "service_body",
                    "const_body",
                    -> {
                        findMemberInBody(current, name)
                    }

                    "class_declaration",
                    "const_declaration",
                    "service_declaration",
                    "mixin_declaration",
                    "enum_declaration",
                    "annotation_declaration",
                    -> {
                        // Shorthand constructor parameters (`const Point(Int x, Int y)`)
                        // declare properties, visible throughout the class body.
                        findShorthandProperty(current, name)
                    }

                    else -> {
                        null
                    }
                }
            if (match != null) {
                logger.info(
                    "resolveByNameInScope '{}' -> {}:{}:{} (scope={})",
                    name,
                    uri.substringAfterLast('/'),
                    match.startLine + 1,
                    match.startColumn + 1,
                    current.type,
                )
                return match.toLocation(uri)
            }
            current = current.parent
        }
        return null
    }

    /**
     * Enumerate all in-scope declarations visible at the given cursor position.
     *
     * Same scope walk as [resolveByNameInScope], but returns the full set of visible declarations
     * rather than the first matching one. Used by the completion provider to surface locals,
     * parameters, and enclosing-scope members in the BODY context.
     *
     * Entries from inner scopes are listed first; if an outer scope declares a name already
     * declared in an inner scope, the outer one is omitted (shadowing).
     */
    fun enumerateInScope(
        tree: XtcTree,
        line: Int,
        column: Int,
        uri: String,
    ): List<SymbolInfo> {
        val cursor = tree.nodeAt(line, column) ?: return emptyList()
        val results = mutableListOf<SymbolInfo>()
        val seen = mutableSetOf<String>()
        var current: XtcNode? = cursor
        while (current != null) {
            val scopeSymbols =
                when (current.type) {
                    "block" -> {
                        blockLocals(current, line, column).map { it.toSymbolInfo(it.text, SymbolKind.PROPERTY, uri) }.toList()
                    }

                    in bindingScopes -> {
                        val kind = if (current.type == "lambda_expression") SymbolKind.PARAMETER else SymbolKind.PROPERTY
                        bindings(current).map { it.toSymbolInfo(it.text, kind, uri) }.toList()
                    }

                    "method_declaration",
                    "function_declaration",
                    "constructor_declaration",
                    -> enumerateParameters(current, uri)

                    "class_body",
                    "module_body",
                    "package_body",
                    "interface_body",
                    "enum_body",
                    "mixin_body",
                    "service_body",
                    "const_body",
                    -> {
                        enumerateMembers(current, uri)
                    }

                    "class_declaration",
                    "const_declaration",
                    "service_declaration",
                    "mixin_declaration",
                    "enum_declaration",
                    "annotation_declaration",
                    -> {
                        enumerateShorthandProperties(current, uri)
                    }

                    else -> {
                        emptyList()
                    }
                }
            for (s in scopeSymbols) {
                if (seen.add(s.name)) {
                    results += s
                }
            }
            current = current.parent
        }
        return results
    }

    /**
     * The name identifiers of the locals that a function or control-flow `block` declares before the cursor: its
     * variable declarations, and the conditional declarations of its `assert` statements, which stay in scope after the
     * assert. Forward references aren't legal Ecstasy, so a declaration that doesn't end before the cursor is ignored.
     */
    private fun blockLocals(
        block: XtcNode,
        cursorLine: Int,
        cursorColumn: Int,
    ): Sequence<XtcNode> =
        block.children
            .asSequence()
            .takeWhile { it.endsBefore(cursorLine, cursorColumn) }
            .flatMap { statement ->
                when (statement.type) {
                    "variable_declaration" -> listOfNotNull(statement.childByFieldName("name")).asSequence()
                    "assert_statement" -> bindings(statement)
                    else -> emptySequence()
                }
            }

    /**
     * The name identifiers that a statement or lambda binds for the code inside it: the conditional declarations
     * (`Int x := ...`) of an `if`, `while`, `do` or `assert`, the variables of a `for`, the resources of a `try` or
     * `using`, the declarations of a `switch`, the exception of a `catch`, and the parameters of a lambda. A negated
     * conditional declaration, `assert !(Int x := ...)`, binds nothing.
     */
    private fun bindings(scope: XtcNode): Sequence<XtcNode> {
        if (scope.type == "lambda_expression") {
            val parameters = scope.childByFieldName("parameters") ?: return emptySequence()
            return if (parameters.type == "identifier") {
                sequenceOf(parameters)
            } else {
                parameters.children
                    .asSequence()
                    .filter { it.type == "parameter" }
                    .mapNotNull { it.childByFieldName("name") }
            }
        }

        fun candidates(node: XtcNode): Sequence<XtcNode> =
            node.children.asSequence().flatMap { child ->
                when {
                    child.type == "identifier" -> sequenceOf(child)
                    child.type in bindingParts && child.children.firstOrNull()?.type != "!" -> candidates(child)
                    else -> emptySequence()
                }
            }
        return candidates(scope).filter(::isBinding)
    }

    /**
     * True when [id] is the name that a local declaration binds where the grammar gives it no `name` field: the
     * identifier after its type, `val` or `var` (`Int x := ...`, `for (Int x : ...)`, `(Int x, y) := ...`), the
     * untyped variable of a `for (x : ...)`, or the untyped parameter of a lambda `x -> ...`. A bare identifier in a
     * tuple assigns a variable that already exists, and binds nothing.
     */
    fun isBinding(id: XtcNode): Boolean {
        val parent = id.parent
        return when {
            id.type != "identifier" || parent == null -> {
                false
            }

            parent.type == "lambda_expression" -> {
                parent.childByFieldName("parameters")?.let { it.startByte == id.startByte && it.endByte == id.endByte } == true
            }

            parent.type in bindingParents -> {
                id.prevSibling?.type in bindingPrefixes ||
                    (parent.type == "for_statement" && id.nextSibling?.type == ":")
            }

            else -> {
                false
            }
        }
    }

    private fun XtcNode.endsBefore(
        cursorLine: Int,
        cursorColumn: Int,
    ): Boolean = endLine < cursorLine || (endLine == cursorLine && endColumn <= cursorColumn)

    /**
     * Find a `parameter` node whose name field matches in the `parameters` child of a
     * method/function/constructor declaration.
     */
    private fun findParameterInMethod(
        method: XtcNode,
        name: String,
    ): XtcNode? {
        val params = method.childByFieldName("parameters") ?: return null
        return params.children
            .asSequence()
            .filter { it.type == "parameter" }
            .mapNotNull { it.childByFieldName("name") }
            .firstOrNull { it.text == name }
    }

    /** Enumerate every named parameter of a method/function/constructor declaration. */
    private fun enumerateParameters(
        method: XtcNode,
        uri: String,
    ): List<SymbolInfo> {
        val params = method.childByFieldName("parameters") ?: return emptyList()
        return params.children
            .asSequence()
            .filter { it.type == "parameter" }
            .mapNotNull { it.childByFieldName("name") }
            .map { name -> name.toSymbolInfo(name.text, SymbolKind.PARAMETER, uri) }
            .toList()
    }

    /**
     * Find a shorthand constructor parameter (`const Point(Int x, Int y)`) of a class-like
     * declaration. These declare properties in Ecstasy, visible throughout the class body.
     */
    private fun findShorthandProperty(
        declaration: XtcNode,
        name: String,
    ): XtcNode? = shorthandPropertyNames(declaration).firstOrNull { it.text == name }

    /**
     * Enumerate every shorthand constructor parameter of a class-like declaration as a PROPERTY
     * symbol.
     */
    private fun enumerateShorthandProperties(
        declaration: XtcNode,
        uri: String,
    ): List<SymbolInfo> =
        shorthandPropertyNames(declaration).map { name -> name.toSymbolInfo(name.text, SymbolKind.PROPERTY, uri) }.toList()

    /** The name nodes of a class-like declaration's shorthand constructor parameters. */
    private fun shorthandPropertyNames(declaration: XtcNode): Sequence<XtcNode> =
        declaration
            .childByType("constructor_parameters")
            ?.childByType("parameters")
            ?.children
            ?.asSequence()
            ?.filter { it.type == "parameter" }
            ?.mapNotNull { it.childByFieldName("name") }
            .orEmpty()

    /**
     * Search a class/module/package/interface/enum/mixin/service/const body for a declared member
     * (property, method, getter, nested type) whose name matches. Members are visible throughout
     * the body, so position is not constrained.
     */
    private fun findMemberInBody(
        body: XtcNode,
        name: String,
    ): XtcNode? =
        body.children
            .asSequence()
            .filter { it.type in memberNodeKinds }
            .mapNotNull { it.childByFieldName("name") }
            .firstOrNull { it.text == name }

    /** Enumerate every declared member (property, method, getter, nested type) in a body. */
    private fun enumerateMembers(
        body: XtcNode,
        uri: String,
    ): List<SymbolInfo> =
        body.children
            .asSequence()
            .mapNotNull { decl ->
                val kind = memberNodeKinds[decl.type] ?: return@mapNotNull null
                val nameNode = decl.childByFieldName("name") ?: return@mapNotNull null
                nameNode.toSymbolInfo(nameNode.text, kind, uri)
            }.toList()

    private companion object {
        // The statements and lambdas that bind names for the code inside them (bindings).
        private val bindingScopes =
            setOf(
                "if_statement",
                "while_statement",
                "do_statement",
                "assert_statement",
                "for_statement",
                "try_statement",
                "using_statement",
                "switch_statement",
                "switch_expression",
                "catch_clause",
                "lambda_expression",
            )

        // The parts of a binding scope's head that hold its declarations, which bindings searches.
        private val bindingParts =
            setOf(
                "if_condition",
                "assert_condition",
                "conditional_declaration",
                "conditional_tuple_pattern",
                "conditional_tuple_element",
                "for_tuple_destructure",
                "for_initializer",
                "for_var_declarations",
                "for_tuple_assignment",
                "tuple_assignment_element",
                "try_resource",
                "using_resource",
                "switch_variable_declaration",
            )

        // The nodes whose identifier children may be a binding without a `name` field (isBinding).
        private val bindingParents =
            setOf(
                "conditional_declaration",
                "conditional_tuple_element",
                "for_statement",
                "for_tuple_destructure",
                "for_var_declarations",
                "tuple_assignment_element",
                "try_resource",
                "using_resource",
                "switch_variable_declaration",
                "catch_clause",
            )

        // What precedes a binding's identifier in those nodes: its type, `val` or `var` (isBinding).
        private val bindingPrefixes = setOf("type_expression", "val", "var")

        // Used by findScopeMembers to recognize declarations inside a body.
        private val memberNodeKinds =
            mapOf(
                "property_declaration" to SymbolKind.PROPERTY,
                "property_getter_declaration" to SymbolKind.PROPERTY,
                "method_declaration" to SymbolKind.METHOD,
                "constructor_declaration" to SymbolKind.CONSTRUCTOR,
                "class_declaration" to SymbolKind.CLASS,
                "interface_declaration" to SymbolKind.INTERFACE,
                "mixin_declaration" to SymbolKind.MIXIN,
                "service_declaration" to SymbolKind.SERVICE,
                "const_declaration" to SymbolKind.CONST,
                "enum_declaration" to SymbolKind.ENUM,
                "annotation_declaration" to SymbolKind.CLASS,
                "package_declaration" to SymbolKind.PACKAGE,
                "typedef_declaration" to SymbolKind.CLASS,
            )

        // Used by findAllDeclarations to map the allDeclarations query's capture keys to a kind.
        private val captureKind: Map<String, SymbolKind> =
            mapOf(
                "module" to SymbolKind.MODULE,
                "package" to SymbolKind.PACKAGE,
                "class" to SymbolKind.CLASS,
                "interface" to SymbolKind.INTERFACE,
                "mixin" to SymbolKind.MIXIN,
                "service" to SymbolKind.SERVICE,
                "const" to SymbolKind.CONST,
                "enum" to SymbolKind.ENUM,
                "method" to SymbolKind.METHOD,
                "constructor" to SymbolKind.CONSTRUCTOR,
                "property" to SymbolKind.PROPERTY,
                // Typedefs surface as CLASS, matching memberNodeKinds' mapping
                // for typedef_declaration.
                "typedef" to SymbolKind.CLASS,
            )

        // Used by findDeclarationAt for the upward AST walk from the cursor.
        private val nodeTypeKind: Map<String, SymbolKind> =
            mapOf(
                "module_declaration" to SymbolKind.MODULE,
                "package_declaration" to SymbolKind.PACKAGE,
                "class_declaration" to SymbolKind.CLASS,
                "interface_declaration" to SymbolKind.INTERFACE,
                "mixin_declaration" to SymbolKind.MIXIN,
                "service_declaration" to SymbolKind.SERVICE,
                "const_declaration" to SymbolKind.CONST,
                "enum_declaration" to SymbolKind.ENUM,
                "method_declaration" to SymbolKind.METHOD,
                "property_declaration" to SymbolKind.PROPERTY,
                "variable_declaration" to SymbolKind.PROPERTY,
            )
    }

    /** Find the declaration containing a given position. */
    fun findDeclarationAt(
        tree: XtcTree,
        line: Int,
        column: Int,
        uri: String,
    ): SymbolInfo? {
        logger.info("findDeclarationAt: {}:{} in {}", line, column, uri.substringAfterLast('/'))
        val node = tree.nodeAt(line, column) ?: return null

        // Walk up to find enclosing declaration
        var current: XtcNode? = node
        while (current != null) {
            val kind = nodeTypeToSymbolKind(current.type)
            if (kind != null) {
                // Use the 'name' field to find the declaration's name node.
                // Falls back to childByType for nodes without field definitions.
                val nameNode =
                    current.childByFieldName("name")
                        ?: current.childByType("identifier")
                        ?: current.childByType("type_name")
                        ?: return null
                return nameNode.toSymbolInfo(nameNode.text, kind, uri).also {
                    logger.info("findDeclarationAt -> '{}' ({})", it.name, kind)
                }
            }
            current = current.parent
        }
        logger.info("findDeclarationAt -> null (no enclosing declaration)")
        return null
    }

    private fun nodeTypeToSymbolKind(type: String): SymbolKind? = nodeTypeKind[type]

    private fun XtcNode.toSymbolInfo(
        name: String,
        kind: SymbolKind,
        uri: String,
        typeSignature: String? = null,
    ) = SymbolInfo(
        name = name,
        qualifiedName = name,
        kind = kind,
        location = toLocation(uri),
        typeSignature = typeSignature,
    )

    /** Find imports in the tree (text only). */
    fun findImports(tree: XtcTree): List<String> {
        logger.info("findImports")
        return buildList {
            executeQuery("imports", importsQuery, tree) { captures ->
                val importNode = captures["import"] ?: return@executeQuery
                add(importNode.text)
            }
        }.also { imports ->
            logger.info("findImports -> {} imports", imports.size)
            if (imports.isNotEmpty()) {
                imports.forEach { logger.info("  '{}'", it) }
            }
        }
    }

    /** Find imports in the tree with their source locations. */
    fun findImportLocations(
        tree: XtcTree,
        uri: String,
    ): List<Pair<String, Location>> {
        logger.info("findImportLocations: uri={}", uri.substringAfterLast('/'))
        return buildList {
            executeQuery("imports", importsQuery, tree) { captures ->
                val importNode = captures["import"] ?: return@executeQuery
                add(importNode.text to importNode.toLocation(uri))
            }
        }.also { imports ->
            logger.info("findImportLocations -> {} imports", imports.size)
            if (imports.isNotEmpty()) {
                imports.forEach { (path, loc) ->
                    logger.info(
                        "  '{}' at {}:{}:{}",
                        path,
                        loc.uri.substringAfterLast('/'),
                        loc.startLine + 1,
                        loc.startColumn + 1,
                    )
                }
            }
        }
    }

    /**
     * Find all comment and string-literal nodes, returned as `(text, location)` pairs.
     *
     * These are the host nodes that may contain URLs, file paths, or other free-text content the
     * editor can hyperlink. Caller is responsible for scanning the text and computing per-match
     * ranges relative to the host node's start position.
     */
    fun findCommentAndStringNodes(
        tree: XtcTree,
        uri: String,
    ): List<Pair<String, Location>> {
        return buildList {
            executeQuery("commentsAndStrings", commentsAndStringsQuery, tree) { captures ->
                val node = captures["text"] ?: return@executeQuery
                add(node.text to node.toLocation(uri))
            }
        }.also { nodes ->
            logger.info("findCommentAndStringNodes -> {} nodes", nodes.size)
        }
    }

    private fun executeQuery(
        queryName: String,
        query: Query,
        tree: XtcTree,
        handler: (Map<String, XtcNode>) -> Unit,
    ) {
        var matchCount = 0
        QueryCursor(query).use { cursor ->
            cursor.findMatches(tree.tsTree.rootNode).forEach { match ->
                matchCount++
                val captures =
                    match.captures().associate { capture ->
                        capture.name() to XtcNode(capture.node(), tree.source)
                    }
                handler(captures)
            }
        }
        logger.info(
            "executeQuery '{}': {} pattern(s), {} match(es)",
            queryName,
            query.patternCount,
            matchCount,
        )
    }

    override fun close() {
        allDeclarationsQuery.close()
        methodDeclarationsQuery.close()
        identifiersQuery.close()
        importsQuery.close()
        commentsAndStringsQuery.close()
    }
}
