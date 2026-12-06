package org.xvm.lsp.adapter.xdk

import org.xvm.compiler.Source
import org.xvm.lsp.adapter.FoldingRange
import org.xvm.lsp.adapter.Range

/**
 * What folding and selection read of a source's syntax tree, copied out of the tree ([XdkAst.outline]), so that an
 * analysis keeps neither the tree nor the compile that built it: a compiled tree refers to the compile's structures, and
 * through them to the compile's own copy of each library it links, the core library among them.
 */
internal class XdkOutline(
    /** The source's text, as the compiler read it; null for a tree without a source. */
    val text: String?,
    /** The blocks and declarations that span more than one line. */
    private val blocks: List<FoldingRange>,
    /** The runs of imports on consecutive lines. */
    private val imports: List<FoldingRange>,
    private val root: Span,
) {
    /** A node's span in the source, with those of the children that a selection expands from ([XdkAst.outline]). */
    class Span(
        val start: Long,
        val end: Long,
        val children: List<Span>,
    )

    /** Blocks and declarations that span more than one line, the comments that do, and runs of imports. */
    fun foldingRanges(): List<FoldingRange> =
        if (text == null) {
            blocks
        } else {
            buildList {
                addAll(blocks)
                addAll(XdkLexical.commentRegions(text))
                addAll(imports)
            }
        }

    /**
     * The ranges of the nodes that contain a position, outermost first, innermost last; empty if the position is outside
     * the document.
     */
    fun chainAt(
        line: Int,
        column: Int,
    ): List<Range> =
        generateSequence(root.takeIf { it.contains(line, column) }) { span ->
            // recovery and generated wrappers can overlap: at a sibling boundary, prefer the span that starts there
            span.children
                .filter { it.contains(line, column) }
                .minWithOrNull(compareByDescending<Span> { it.start }.thenBy { it.end })
        }.map { XdkAst.spanOf(it.start, it.end) }.toList()

    private fun Span.contains(
        line: Int,
        column: Int,
    ): Boolean {
        val startLine = Source.calculateLine(start)
        val endLine = Source.calculateLine(end)
        if (line !in startLine..endLine) {
            return false
        }
        if (line == startLine && column < Source.calculateOffset(start)) {
            return false
        }
        return !(line == endLine && column > Source.calculateOffset(end))
    }
}
