package org.xvm.lsp.adapter.xdk

import org.xvm.asm.XvmStructure
import org.xvm.compiler.Source
import org.xvm.compiler.ast.AstNode
import org.xvm.compiler.ast.ImportStatement
import org.xvm.compiler.ast.MethodDeclarationStatement
import org.xvm.compiler.ast.PropertyDeclarationStatement
import org.xvm.compiler.ast.StatementBlock
import org.xvm.compiler.ast.TypeCompositionStatement
import org.xvm.compiler.ast.TypedefStatement
import org.xvm.compiler.ast.partial.IncompleteDeclarationStatement
import org.xvm.lsp.adapter.FoldingRange
import org.xvm.lsp.adapter.Position
import org.xvm.lsp.adapter.Range
import org.xvm.lsp.model.Location
import org.xvm.lsp.util.runs
import java.util.IdentityHashMap

/**
 * Reading a compiled document's AST for the questions an editor asks about a position.
 *
 * The AST exposes children and source spans for folding and selection. Semantic queries use the
 * compiler-owned snapshot cached by [XdkAdapter].
 */
internal object XdkAst {
    /**
     * Locate a written closing brace for a member insertion. Semicolon-only declarations can have
     * compiler-generated bodies with zero positions; those bodies are not source edit destinations.
     * Inspect existing children rather than creating a body with `ensureBody()`.
     */
    fun memberInsertion(node: TypeCompositionStatement): SemanticModel.Position? {
        val body = node.childNodes().filterIsInstance<StatementBlock>().singleOrNull() ?: return null
        if (body.endPosition <= body.startPosition ||
            body.startPosition < node.startPosition || body.endPosition > node.endPosition
        ) {
            return null
        }
        val source = node.source.copy()
        source.position = body.startPosition
        if (!source.hasNext() || source.next() != '{') return null
        source.position = body.endPosition
        source.rewind()
        val insertion = source.position
        if (source.next() != '}') return null
        return modelPositionOf(insertion)
    }

    /**
     * Attempt-local structure ownership; binary structures cannot acquire a guessed source span.
     */
    fun declarationLocations(
        roots: Collection<AstNode>,
        sourceUris: Map<String, String>,
    ): Map<XvmStructure, Location> {
        val locations = IdentityHashMap<XvmStructure, Location>()

        fun visit(node: AstNode) {
            val declaration =
                when (node) {
                    is TypeCompositionStatement -> node.component to node.nameToken
                    is MethodDeclarationStatement -> node.component to node.nameToken
                    is PropertyDeclarationStatement -> node.component to node.nameToken
                    is TypedefStatement -> node.component to node.nameToken
                    else -> null
                }
            val uri = node.source?.fileName?.let(sourceUris::get)
            if (declaration != null && uri != null) {
                val (structure, token) = declaration
                if (structure != null && token != null) {
                    val range = spanOf(token.startPosition, token.endPosition)
                    locations[structure] =
                        Location(
                            uri,
                            range.start.line,
                            range.start.column,
                            range.end.line,
                            range.end.column,
                        )
                    locations[structure.identityConstant] = locations.getValue(structure)
                }
            }
            node.childNodes().forEach(::visit)
        }
        roots.forEach(::visit)
        return locations
    }

    /** Each source keeps its own structural root even when module assembly nests the trees. */
    fun rootsBySource(root: AstNode?): Map<String, AstNode> =
        buildMap {
            fun visit(node: AstNode) {
                node.source?.fileName?.let { putIfAbsent(it, node) }
                node.childNodes().forEach(::visit)
            }
            root?.let(::visit)
        }

    /** What folding and selection read of [root], a source's tree, kept once the tree is gone. */
    fun outline(root: AstNode): XdkOutline =
        XdkOutline(root.source?.toRawString(), foldingRegions(root), importRegions(root), span(root, root))

    /**
     * The span of [node], of [root]'s tree, with those of the children that a selection expands into: the children of
     * [root]'s own source within [node]'s span. Recovery and generated wrappers can overlap; never expand into a child
     * outside its written parent's span.
     */
    private fun span(
        node: AstNode,
        root: AstNode,
    ): XdkOutline.Span {
        val start = node.startPosition
        val end = node.endPosition
        val children =
            node
                .childList()
                .filter { it.belongsTo(root) }
                .map { span(it, root) }
                .filter { it.start >= start && it.end <= end }
        return XdkOutline.Span(start, end, children.ifEmpty { emptyList() })
    }

    /**
     * The regions worth collapsing: anything that spans more than one line and is a block or a
     * declaration. An editor offers a fold per region, so a region per expression would be noise.
     */
    private fun foldingRegions(root: AstNode): List<FoldingRange> {
        val found = linkedMapOf<Pair<Int, Int>, FoldingRange>()
        val lines =
            root.source
                ?.toRawString()
                ?.lines()
                .orEmpty()

        fun walk(node: AstNode) {
            if (!node.belongsTo(root)) return
            if (
                node is StatementBlock ||
                node is TypeCompositionStatement ||
                node is IncompleteDeclarationStatement
            ) {
                val start = lineOf(node.startPosition)
                val end = lineOf(node.endPosition)
                if (end > start) {
                    val column = columnOf(node.endPosition)
                    // Keep the heading line and a real closing brace visible. An unfinished
                    // region ends at its actual source boundary; never invent a delimiter.
                    val endCharacter =
                        if (lines.getOrNull(end)?.getOrNull(column - 1) == '}') {
                            column - 1
                        } else {
                            column
                        }
                    found.putIfAbsent(
                        start to end,
                        FoldingRange(start, end, endCharacter = endCharacter),
                    )
                }
            }
            node.childList().forEach(::walk)
        }
        walk(root)
        return found.values.toList()
    }

    /** Each run of imports of a parent on consecutive lines, as a region to collapse, when it has more than one. */
    private fun importRegions(root: AstNode): List<FoldingRange> {
        fun runs(node: AstNode): List<List<AstNode>> {
            if (!node.belongsTo(root)) return emptyList()
            val children = node.childList()
            val imports =
                children.runs { child, next ->
                    child is ImportStatement && next is ImportStatement && lineOf(next.startPosition) == lineOf(child.endPosition) + 1
                }
            return imports.filter { it.size > 1 } + children.flatMap(::runs)
        }
        return runs(root)
            .map { FoldingRange(lineOf(it.first().startPosition), lineOf(it.last().endPosition), FoldingRange.FoldingKind.IMPORTS) }
    }

    fun spanOf(
        start: Long,
        end: Long,
    ): Range =
        Range(
            start = Position(lineOf(start), columnOf(start)),
            end = Position(lineOf(end), columnOf(end)),
        )

    /** The compiler's packed source [position] as a semantic model position. */
    fun modelPositionOf(position: Long): SemanticModel.Position = SemanticModel.Position(lineOf(position), columnOf(position))

    /** The text from the compiler's packed source position [start] to [end] as a semantic model range. */
    fun modelSpanOf(
        start: Long,
        end: Long,
    ): SemanticModel.Range = SemanticModel.Range(modelPositionOf(start), modelPositionOf(end))

    private fun lineOf(position: Long): Int = Source.calculateLine(position)

    private fun columnOf(position: Long): Int = Source.calculateOffset(position)

    // Parent pointers are installed during compilation. Before that, children without their own
    // Source inherit the source of the syntax tree being traversed.
    private fun AstNode.belongsTo(root: AstNode): Boolean = source == null || source === root.source

    /**
     * [AstNode.children] is an iterator that supports replacement during a compiler pass; a reader
     * wants a list, taken once.
     */
    private fun AstNode.childList(): List<AstNode> = childNodes().toList()
}

/** The node and every node under it, depth first, in source order. */
internal fun AstNode.descendants(): Sequence<AstNode> = sequenceOf(this) + childNodes().asSequence().flatMap { it.descendants() }
