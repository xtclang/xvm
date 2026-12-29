package org.xvm.lsp.adapter

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.xvm.lsp.adapter.CodeAction.CodeActionKind
import org.xvm.lsp.model.Location
import org.xvm.lsp.model.SymbolInfo
import org.xvm.lsp.model.SymbolInfo.SymbolKind

/**
 * Backend-agnostic code action provider that works with any [AdapterTree]/[AdapterNode]
 * implementation.
 *
 * Currently, offers:
 * - Organize imports (sort alphabetically)
 * - Remove unused imports (names not referenced elsewhere in the file)
 * - Generate documentation comment (insert skeleton with @param entries)
 *
 * It adds no import: that needs the path of the type and of its module, which the syntax alone does not give.
 *
 * Query-engine-specific data (imports, declarations, identifier lookups) is passed via
 * [CodeActionQueryData] so that both tree-sitter and compiler adapters can provide the same
 * information from their own backends.
 *
 * Stateless — a single instance is shared across all code action requests.
 */
class AdapterCodeActions {
    private val logger: Logger = LoggerFactory.getLogger(AdapterCodeActions::class.java)

    /** Build all available code actions for the given document. */
    fun getCodeActions(
        tree: AdapterTree,
        uri: String,
        range: Range,
        queryData: CodeActionQueryData,
    ): List<CodeAction> =
        buildList {
            buildOrganizeImportsAction(tree, uri)?.let {
                logger.info("getCodeActions: adding organize-imports action")
                add(it)
            } ?: logger.info("getCodeActions: organize-imports not applicable")

            val removeUnused = buildRemoveUnusedImportActions(uri, queryData)
            logger.info(
                "getCodeActions: remove-unused-import candidates={}",
                removeUnused.map { it.title },
            )
            addAll(removeUnused)

            val docComments = buildGenerateDocCommentActions(tree, uri, range, queryData.declarations)
            logger.info("getCodeActions: doc-comment candidates={}", docComments.map { it.title })
            addAll(docComments)
        }.also {
            logger.info("getCodeActions -> {} actions", it.size)
        }

    private fun buildOrganizeImportsAction(
        tree: AdapterTree,
        uri: String,
    ): CodeAction? {
        val importNodes = tree.root.children.filter { it.type == "import_statement" }
        if (importNodes.size < 2) {
            logger.info(
                "getCodeActions: organize-imports skipped, import count={}",
                importNodes.size,
            )
            return null
        }

        val sortedTexts = importNodes.map { it.text }.sorted()
        val currentTexts = importNodes.map { it.text }
        if (sortedTexts == currentTexts) {
            logger.info("getCodeActions: organize-imports skipped, imports already sorted")
            return null
        }

        val firstImport = importNodes.first()
        val lastImport = importNodes.last()
        val replaceRange =
            Range(
                Position(firstImport.startLine, firstImport.startColumn),
                Position(lastImport.endLine, lastImport.endColumn),
            )
        val edit =
            WorkspaceEdit(
                mapOf(uri to listOf(TextEdit(replaceRange, sortedTexts.joinToString("\n")))),
            )
        return CodeAction("Organize Imports", CodeActionKind.SOURCE_ORGANIZE_IMPORTS, edit = edit)
    }

    private fun buildRemoveUnusedImportActions(
        uri: String,
        queryData: CodeActionQueryData,
    ): List<CodeAction> =
        queryData.importLocations.mapNotNull { (importPath, loc) ->
            val simpleName = importPath.substringAfterLast(".")
            val allOccurrences = queryData.findIdentifiers(simpleName)
            // If the name appears only in the import itself (or not at all), it's unused
            val usagesOutsideImport = allOccurrences.count { it.startLine != loc.startLine }
            if (usagesOutsideImport > 0) {
                logger.info(
                    "getCodeActions: import '{}' kept, usagesOutsideImport={}",
                    simpleName,
                    usagesOutsideImport,
                )
                return@mapNotNull null
            }

            val deleteRange = Range(Position(loc.startLine, 0), Position(loc.startLine + 1, 0))
            val edit = WorkspaceEdit(mapOf(uri to listOf(TextEdit(deleteRange, ""))))
            logger.info(
                "getCodeActions: import '{}' marked unused at line {}",
                simpleName,
                loc.startLine,
            )
            CodeAction("Remove unused import '$simpleName'", CodeActionKind.SOURCE, edit = edit)
        }

    // ========================================================================
    // Generate documentation comment
    // ========================================================================

    private fun buildGenerateDocCommentActions(
        tree: AdapterTree,
        uri: String,
        range: Range,
        declarations: List<SymbolInfo>,
    ): List<CodeAction> {
        val lines = tree.source.split("\n")
        val filtered =
            declarations.filter {
                it.location.startLine in range.start.line..range.end.line
            }
        logger.info(
            "getCodeActions: doc-comment scan range={}..{} declarationsInRange={}",
            range.start.line,
            range.end.line,
            filtered.map { "${it.kind}:${it.name}@${it.location.startLine}" },
        )

        return filtered.mapNotNull { decl ->
            val declLine = decl.location.startLine
            // Check if there is already a doc comment above
            val prevLine = if (declLine > 0) lines[declLine - 1].trimEnd() else ""
            if (prevLine.endsWith("*/")) {
                logger.info(
                    "getCodeActions: doc-comment skipped for '{}' at line {}, already documented",
                    decl.name,
                    declLine,
                )
                return@mapNotNull null
            }

            val skeleton = buildDocSkeleton(tree, decl.kind, declLine, lines)
            val insertEdit =
                TextEdit(
                    range = Range(Position(declLine, 0), Position(declLine, 0)),
                    newText = skeleton,
                )
            CodeAction(
                title = "Generate documentation comment",
                kind = CodeActionKind.SOURCE,
                edit = WorkspaceEdit(mapOf(uri to listOf(insertEdit))),
            )
        }
    }

    private fun buildDocSkeleton(
        tree: AdapterTree,
        kind: SymbolKind,
        declLine: Int,
        lines: List<String>,
    ): String {
        val indent = lines[declLine].takeWhile { it == ' ' }
        val sb = StringBuilder()
        sb.appendLine("$indent/**")
        sb.appendLine("$indent * TODO: add description.")

        // Extract parameters if this is a method or constructor
        if (kind == SymbolKind.METHOD || kind == SymbolKind.CONSTRUCTOR) {
            val firstNonWs = lines[declLine].indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
            val node = tree.nodeAt(declLine, firstNonWs)
            val methodNode =
                node?.let {
                    generateSequence(it) { n -> n.parent }
                        .firstOrNull { n ->
                            n.type == "method_declaration" || n.type == "constructor_declaration"
                        }
                }
            val paramsNode = methodNode?.childByFieldName("parameters")
            paramsNode
                ?.children
                ?.filter { it.type == "parameter" }
                ?.forEach { param ->
                    val paramName = param.childByFieldName("name")?.text ?: return@forEach
                    sb.appendLine("$indent * @param $paramName TODO")
                }
        }

        sb.appendLine("$indent */")
        return sb.toString()
    }
}

/**
 * Pre-computed query data passed to [AdapterCodeActions] to decouple it from any specific query
 * engine implementation.
 *
 * The adapter (tree-sitter, compiler, etc.) populates this from its own backend before calling code
 * action methods.
 *
 * @property importLocations Import path → source location pairs for each import statement
 * @property declarations All declarations found in the document
 * @property findIdentifiers Callback to find all occurrences of a given identifier name
 */
data class CodeActionQueryData(
    val importLocations: List<Pair<String, Location>>,
    val declarations: List<SymbolInfo>,
    val findIdentifiers: (name: String) -> List<Location>,
)
