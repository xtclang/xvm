package org.xvm.lsp.adapter

import org.slf4j.Logger
import org.slf4j.LoggerFactory

/**
 * Backend-agnostic formatter that works with any [AdapterTree]/[AdapterNode] implementation.
 *
 * Handles:
 * - Document formatting (re-indentation, trailing whitespace, final newline)
 * - Range formatting (same as document but scoped to a line range)
 * - On-type formatting (auto-indent on Enter, closing brace/paren)
 *
 * Stateless — a single instance is shared across all formatting requests.
 */
class AdapterFormatter {
    private val logger: Logger = LoggerFactory.getLogger(AdapterFormatter::class.java)

    companion object {
        // --- AST node type sets for formatting ---

        internal val classBodyTypes =
            setOf(
                "class_body",
                "module_body",
                "package_body",
                "enum_body",
            )

        internal val blockTypes = setOf("block")

        internal val indentParentTypes =
            setOf(
                "class_body",
                "module_body",
                "package_body",
                "enum_body",
                "block",
                "case_clause",
            )

        internal val declarationTypes =
            setOf(
                "class_declaration",
                "interface_declaration",
                "mixin_declaration",
                "service_declaration",
                "const_declaration",
                "enum_declaration",
                "module_declaration",
            )

        internal val controlFlowTypes =
            setOf(
                "if_statement",
                "for_statement",
                "while_statement",
                "do_statement",
                "try_statement",
                "catch_clause",
                "using_statement",
            )

        internal val stringLiteralTypes =
            setOf(
                "string_literal",
                "multiline_literal",
                "template_literal",
                "multiline_template_literal",
            )

        internal val switchTypes =
            setOf(
                "switch_statement",
                "switch_expression",
            )

        internal val commentTypes =
            setOf(
                "doc_comment",
                "block_comment",
            )

        /** Sentinel: line is inside a string literal and must not be modified. */
        private const val SKIP_INDENT = -1

        /** The edit that strips the trailing whitespace of [line], line [index] of a document, or null if it has none. */
        internal fun trailingWhitespaceEdit(
            index: Int,
            line: String,
        ): TextEdit? {
            val trimmed = line.trimEnd()
            if (trimmed.length == line.length) return null
            return TextEdit(
                range =
                    Range(
                        start = Position(index, trimmed.length),
                        end = Position(index, line.length),
                    ),
                newText = "",
            )
        }

        /** The edit that ends [content], whose lines are [lines], with a line break, or null if it is empty or has one. */
        internal fun finalNewlineEdit(
            content: String,
            lines: List<String>,
        ): TextEdit? {
            if (content.isEmpty() || content.endsWith("\n")) return null
            val end = Position(lines.size - 1, lines.last().length)
            return TextEdit(range = Range(start = end, end = end), newText = "\n")
        }
    }

    // ========================================================================
    // Document / range formatting
    // ========================================================================

    /**
     * Format an entire document: fix indentation, strip trailing whitespace, insert final newline.
     */
    fun formatDocument(
        tree: AdapterTree,
        content: String,
        config: FormattingConfig,
        options: FormattingOptions,
    ): List<TextEdit> = buildFormattingEdits(tree, content, config, options, startLine = 0, endLine = null)

    /** Format a range of lines within the document. */
    fun formatRange(
        tree: AdapterTree,
        content: String,
        range: Range,
        config: FormattingConfig,
        options: FormattingOptions,
    ): List<TextEdit> =
        buildFormattingEdits(
            tree,
            content,
            config,
            options,
            startLine = range.start.line,
            endLine = range.end.line,
        )

    /**
     * Build formatting edits for a line range (or the whole document when [endLine] is null).
     *
     * For each line, computes the correct indentation from the AST and emits an edit if the actual
     * indentation differs. Also strips trailing whitespace, and for a whole document inserts a final newline,
     * as the options ask.
     */
    private fun buildFormattingEdits(
        tree: AdapterTree,
        content: String,
        config: FormattingConfig,
        options: FormattingOptions,
        startLine: Int,
        endLine: Int?,
    ): List<TextEdit> =
        buildList {
            val lines = content.split("\n")
            val lastLine = endLine ?: (lines.size - 1)
            val isFullDocument = endLine == null

            for (i in startLine..minOf(lastLine, lines.size - 1)) {
                val line = lines[i]

                // Indentation fix
                val desiredIndent = computeLineIndent(tree, i, lines, config)
                if (desiredIndent != SKIP_INDENT) {
                    val currentIndent = line.takeWhile { it == ' ' }.length
                    if (desiredIndent != currentIndent && line.isNotBlank()) {
                        add(makeIndentEdit(i, currentIndent, desiredIndent))
                    }
                }

                // Trailing whitespace removal, only as the options ask: for a whole document too, as in the compiler adapter
                if (options.trimTrailingWhitespace) {
                    trailingWhitespaceEdit(i, line)?.let(::add)
                }
            }

            // Insert final newline if missing. Ecstasy default is true; user can override
            // via editor settings (insertFinalNewline = false).
            if (isFullDocument && options.insertFinalNewline) {
                finalNewlineEdit(content, lines)?.let(::add)
            }
        }.also {
            logger.info("format -> {} edits", it.size)
        }

    /**
     * Compute the correct indentation for a single line based on its AST context.
     *
     * Uses structural depth (counting indent-parent ancestors in the AST) rather than reading
     * indentation from the source. This is critical for correctly formatting files that are already
     * misindented.
     *
     * Returns [SKIP_INDENT] for lines inside string literals (must not be modified). Returns 0 for
     * blank lines.
     */
    private fun computeLineIndent(
        tree: AdapterTree,
        lineIndex: Int,
        lines: List<String>,
        config: FormattingConfig,
    ): Int {
        val line = lines[lineIndex]
        val trimmed = line.trimStart()

        // 1. Blank lines -> 0 indent (removes trailing whitespace on blank lines)
        if (trimmed.isEmpty()) return 0

        val firstNonWsCol = line.length - trimmed.length

        // 2. Check if inside string literal -> skip
        val node = tree.nodeAt(lineIndex, firstNonWsCol) ?: return 0
        if (isInsideStringLiteral(node)) return SKIP_INDENT

        // 3. Doc/block comment interior lines
        val commentAncestor =
            generateSequence(node) { it.parent }.firstOrNull { it.type in commentTypes }
        if (commentAncestor != null && commentAncestor.startLine != lineIndex) {
            // Interior or closing line of a comment, not the opening line.
            // Align " *" one space to the right of the comment's structural indent.
            return countIndentDepth(commentAncestor) * config.indentSize + 1
        }

        // 4. Closing brace -> match the opening construct; a switch's body is no block, so its brace
        //    aligns with the switch itself
        if (trimmed.startsWith("}")) {
            val enclosingBlock = closedBy(node) ?: return 0
            if (enclosingBlock.type in switchTypes) return countIndentDepth(enclosingBlock) * config.indentSize
            val ownerNode = enclosingBlock.parent ?: return 0
            return countIndentDepth(ownerNode) * config.indentSize
        }

        // 5. Closing paren -> match the opening paren's construct
        if (trimmed.startsWith(")")) {
            val enclosing = parenthesized(node, lineIndex)
            if (enclosing != null) {
                return countIndentDepth(enclosing) * config.indentSize
            }
        }

        // 5b. Interior of multi-line paren construct -> continuation indent from owner
        val parenAncestor = parenthesized(node, lineIndex)
        if (parenAncestor != null) {
            return countIndentDepth(parenAncestor) * config.indentSize + config.indentSize
        }

        // 6. Case labels -> in XDK style, a switch statement's align with the switch and a switch
        //    expression's are one level inside it
        if (
            trimmed.startsWith("case ") ||
            trimmed.startsWith("default:") ||
            trimmed.startsWith("default ")
        ) {
            val switchNode =
                generateSequence(node) { it.parent }.firstOrNull { it.type in switchTypes }
            if (switchNode != null) {
                val inside = if (switchNode.type == "switch_expression") 1 else 0
                return (countIndentDepth(switchNode) + inside) * config.indentSize
            }
        }

        // 7. Continuation lines (extends, implements, incorporates, delegates)
        if (isContinuationLine(trimmed)) {
            val declNode =
                generateSequence(node) { it.parent }.firstOrNull { it.type in declarationTypes }
            if (declNode != null) {
                return countIndentDepth(declNode) * config.indentSize +
                    config.continuationIndentSize
            }
        }

        // 8. General case: count indent-parent ancestors for structural depth
        return countIndentDepth(node) * config.indentSize
    }

    /** The nearest block, class body or switch around [node]: what a closing brace on its line closes. */
    private fun closedBy(node: AdapterNode): AdapterNode? =
        generateSequence(node) { it.parent }
            .firstOrNull { it.type in blockTypes || it.type in classBodyTypes || it.type in switchTypes }

    /** The nearest of [node] and its ancestors that opens with a parenthesis and starts on a line before [line]. */
    private fun parenthesized(
        node: AdapterNode,
        line: Int,
    ): AdapterNode? =
        generateSequence(node) { it.parent }.firstOrNull { ancestor ->
            val firstChild = ancestor.children.firstOrNull()
            firstChild != null && firstChild.type == "(" && ancestor.startLine < line
        }

    /**
     * Count the number of indent-parent ancestors to determine structural nesting depth. Includes
     * the node itself if it is an indent parent type.
     */
    private fun countIndentDepth(node: AdapterNode): Int {
        var depth = 0
        generateSequence(node) { it.parent }
            .forEach { n ->
                if (n.type in indentParentTypes) depth++
            }
        return depth
    }

    // ========================================================================
    // On-type formatting (auto-indent)
    // ========================================================================

    /** Handle a character typed by the user and return indentation edits. */
    fun onTypeFormatting(
        tree: AdapterTree,
        line: Int,
        column: Int,
        ch: String,
        config: FormattingConfig,
    ): List<TextEdit> =
        when (ch) {
            "\n" -> handleEnter(tree, line, config)
            "}", ")" -> handleCloseDelimiter(tree, line, column, ch.single())
            ";" -> emptyList()
            else -> emptyList()
        }

    /**
     * Handle Enter key: determine the correct indentation for the new line based on what the
     * previous line ends with and the AST context.
     */
    private fun handleEnter(
        tree: AdapterTree,
        line: Int,
        config: FormattingConfig,
    ): List<TextEdit> {
        val source = tree.source
        val lines = source.split("\n")

        val prevLineIndex = line - 1
        if (prevLineIndex < 0 || prevLineIndex >= lines.size) return emptyList()

        // Guard: don't adjust indentation inside string literals.
        val nodeAtCursor = tree.nodeAt(prevLineIndex, 0)
        if (nodeAtCursor != null && isInsideStringLiteral(nodeAtCursor)) return emptyList()

        val prevLine = lines[prevLineIndex]
        val prevTrimmed = prevLine.trimEnd()
        val prevIndent = prevLine.takeWhile { it == ' ' }.length
        val currentLine = lines.getOrNull(line).orEmpty()
        val currentTrimmed = currentLine.trimStart()

        // Doc/block comment continuation: insert " * " prefix on Enter inside comments.
        // Try multiple column positions since tree.nodeAt(line, 0) may return a node
        // outside the comment when there's leading whitespace.
        val commentEdit =
            handleCommentContinuation(tree, prevLineIndex, line, lines, prevTrimmed, prevIndent)
        if (commentEdit != null) return commentEdit

        // IntelliJ may compact an auto-inserted empty block onto the previous line as "{}" before sending Enter
        // formatting, and commonly auto-inserts the closing brace of a "{" when Enter is pressed after it, so that the
        // current line already contains only "}" with editor-provided indentation. Either way, replace the current
        // line's indentation with a proper skeleton: an indented blank body line plus a correctly aligned closing
        // brace line.
        val compactEmptyBlock = prevTrimmed.endsWith("{}")
        if (compactEmptyBlock || (prevTrimmed.endsWith("{") && currentTrimmed.startsWith("}"))) {
            val closingIndent =
                when {
                    isContinuationLine(prevTrimmed) -> findDeclarationIndent(tree, prevLineIndex)
                    else -> prevIndent
                }
            val bodyIndent = closingIndent + config.indentSize
            val currentIndent = currentLine.takeWhile { it == ' ' }.length
            val replacement = " ".repeat(bodyIndent) + "\n" + " ".repeat(closingIndent)
            logger.info(
                "onTypeFormatting[enter]: {} at line {} prev='{}' bodyIndent={} closingIndent={} currentIndent={}",
                if (compactEmptyBlock) "compact-empty-block split" else "auto-close skeleton",
                line,
                summarizeLine(prevTrimmed),
                bodyIndent,
                closingIndent,
                currentIndent,
            )
            return listOf(
                TextEdit(
                    range =
                        Range(
                            start = Position(line, 0),
                            end = Position(line, currentIndent),
                        ),
                    newText = replacement,
                ),
            )
        }

        val (reason, desiredIndent) =
            when {
                // Continuation keyword ending with '{' -> body indent from declaration start.
                // Must be checked BEFORE the generic endsWith("{") to avoid matching as plain
                // brace.
                isContinuationLine(prevTrimmed) && prevTrimmed.endsWith("{") -> {
                    "continuation-with-brace" to
                        (findDeclarationIndent(tree, prevLineIndex) + config.indentSize)
                }

                // Continuation keyword (extends, implements, etc.) NOT ending with '{'
                isContinuationLine(prevTrimmed) && !prevTrimmed.endsWith("{") -> {
                    "continuation" to
                        (findDeclarationIndent(tree, prevLineIndex) + config.continuationIndentSize)
                }

                // Previous line ends with '{' -> indent one level deeper
                prevTrimmed.endsWith("{") -> {
                    "open-brace" to (prevIndent + config.indentSize)
                }

                // Previous line ends with ':' inside a case_clause -> indent for case body
                prevTrimmed.endsWith(":") && isInsideCaseClause(tree, prevLineIndex) -> {
                    "case-clause" to (prevIndent + config.indentSize)
                }

                // Previous line ends with '->' -> indent lambda/case expression body
                prevTrimmed.endsWith("->") -> {
                    "arrow-body" to (prevIndent + config.indentSize)
                }

                // Previous line ends with '}' -> maintain the brace's indent level
                prevTrimmed.endsWith("}") -> {
                    "after-closing-brace" to prevIndent
                }

                // Default: use AST context
                else -> {
                    "ast-context" to
                        computeDesiredIndent(tree, prevLineIndex, prevIndent, config.indentSize)
                }
            }

        val currentIndent =
            if (line < lines.size) {
                lines[line].takeWhile { it == ' ' }.length
            } else {
                0
            }

        logger.info(
            "onTypeFormatting[enter]: line={} reason={} prev='{}' current='{}' desiredIndent={} currentIndent={}",
            line,
            reason,
            summarizeLine(prevTrimmed),
            summarizeLine(currentTrimmed),
            desiredIndent,
            currentIndent,
        )

        if (desiredIndent == currentIndent) return emptyList()

        return listOf(makeIndentEdit(line, currentIndent, desiredIndent))
    }

    /**
     * Outdent a closing brace or parenthesis to match its opening construct's line.
     * Braces align with the block owner; parentheses align with the opening parenthesis.
     */
    private fun handleCloseDelimiter(
        tree: AdapterTree,
        line: Int,
        column: Int,
        closing: Char,
    ): List<TextEdit> {
        val source = tree.source
        val lines = source.split("\n")
        val currentLine = lines.getOrNull(line) ?: return emptyList()

        val currentIndent = currentLine.takeWhile { it == ' ' }.length

        // LSP reports the cursor after the typed character. Prefer the delimiter's actual
        // position, falling back to the reported column if that lookup finds no node.
        val delimiterCol = currentLine.indexOf(closing)
        val node =
            tree.nodeAt(line, if (delimiterCol >= 0) delimiterCol else column)
                ?: tree.nodeAt(line, column)
                ?: return emptyList()

        val refLine =
            if (closing == '}') {
                val enclosingBlock = closedBy(node) ?: return emptyList()
                val ownerNode = enclosingBlock.parent
                when (ownerNode?.type.takeUnless { enclosingBlock.type in switchTypes }) {
                    in declarationTypes,
                    "method_declaration",
                    "function_declaration",
                    "constructor_declaration",
                    -> ownerNode!!.startLine

                    in controlFlowTypes -> ownerNode!!.startLine

                    // a switch's own braces close it, so the brace aligns with the switch's line
                    else -> enclosingBlock.startLine
                }
            } else {
                // Parameter lists, argument lists and conditions start with an opening
                // parenthesis. Only align to an ancestor that starts on an earlier line.
                val enclosing = parenthesized(node, line) ?: return emptyList()
                enclosing.startLine
            }

        val desiredIndent = getLineIndent(source, refLine)
        logger.info(
            "onTypeFormatting[{}]: line={} column={} refLine={} desiredIndent={} currentIndent={}",
            if (closing == '}') "close-brace" else "close-paren",
            line,
            column,
            refLine,
            desiredIndent,
            currentIndent,
        )

        if (desiredIndent == currentIndent) return emptyList()

        return listOf(makeIndentEdit(line, currentIndent, desiredIndent))
    }

    /**
     * Handle Enter inside a doc comment or block comment.
     *
     * Returns a list of edits that insert " * " continuation prefix on the new line, aligned with
     * the "*" on the opening line, or that align the new line when it holds the comment's closing.
     * Returns null if not inside a comment.
     */
    private fun handleCommentContinuation(
        tree: AdapterTree,
        prevLineIndex: Int,
        line: Int,
        lines: List<String>,
        prevTrimmed: String,
        prevIndent: Int,
    ): List<TextEdit>? {
        // Try multiple column positions on the previous line to find a comment node.
        // Column 0 may land outside the comment when there's leading whitespace.
        val prevLineLen = lines.getOrNull(prevLineIndex)?.length ?: 0
        val columnsToTry = listOf(0, prevIndent, (prevLineLen - 1).coerceAtLeast(0))
        val commentType =
            columnsToTry.firstNotNullOfOrNull { col ->
                val node = tree.nodeAt(prevLineIndex, col) ?: return@firstNotNullOfOrNull null
                generateSequence(node) { it.parent }
                    .firstOrNull { it.type == "doc_comment" || it.type == "block_comment" }
            } ?: return null

        // Don't continue after the closing "*/" line
        if (prevTrimmed.endsWith("*/")) return null

        // Determine the prefix to insert. The " * " aligns with the opening "/**" or "/*":
        // The opening line's indent + 1 space gives us the " *" column.
        val commentStartLine = commentType.startLine
        val commentIndent =
            if (commentStartLine in lines.indices) {
                lines[commentStartLine].takeWhile { it == ' ' }.length
            } else {
                prevIndent
            }

        val prefix = " ".repeat(commentIndent) + " * "
        val closing = " ".repeat(commentIndent) + " */"

        val currentIndent =
            if (line < lines.size) {
                lines[line].takeWhile { it == ' ' }.length
            } else {
                0
            }

        // Doc comment skeleton: when Enter is pressed right after "/**" and the next line
        // has "*/" (auto-closed), insert " * " on the cursor line and keep the closing.
        // This creates the skeleton: /** \n * |\n */
        val isOpeningLine = prevTrimmed.endsWith("/**") || prevTrimmed.endsWith("/*")
        val nextLineIsClose = line < lines.size && lines[line].trimStart().startsWith("*/")
        if (isOpeningLine && nextLineIsClose) {
            // Insert " * \n " + closing on the next line
            return listOf(
                TextEdit(
                    range =
                        Range(
                            start = Position(line, 0),
                            end = Position(line, currentIndent),
                        ),
                    newText = prefix + "\n" + closing,
                ),
            )
        }

        // Enter just before an inline "*/": the new line closes the comment, so it is aligned, not continued
        if (nextLineIsClose) {
            val closingIndent = commentIndent + 1 // under the opening's "*"
            return if (currentIndent == closingIndent) emptyList() else listOf(makeIndentEdit(line, currentIndent, closingIndent))
        }

        // Normal continuation: just insert " * " prefix
        return listOf(
            TextEdit(
                range =
                    Range(
                        start = Position(line, 0),
                        end = Position(line, currentIndent),
                    ),
                newText = prefix,
            ),
        )
    }

    // --- Helpers ---

    private fun isContinuationLine(trimmedLine: String): Boolean {
        val stripped = trimmedLine.trimStart()
        return stripped.startsWith("extends ") ||
            stripped.startsWith("implements ") ||
            stripped.startsWith("incorporates ") ||
            stripped.startsWith("delegates ")
    }

    private fun isInsideCaseClause(
        tree: AdapterTree,
        lineIndex: Int,
    ): Boolean {
        val node = tree.nodeAt(lineIndex, 0) ?: return false
        return generateSequence(node) { it.parent }.any { it.type == "case_clause" }
    }

    private fun isInsideStringLiteral(node: AdapterNode): Boolean =
        generateSequence(node) { it.parent }.any { it.type in stringLiteralTypes }

    private fun findDeclarationIndent(
        tree: AdapterTree,
        lineIndex: Int,
    ): Int {
        val node = tree.nodeAt(lineIndex, 0) ?: return 0
        val decl =
            generateSequence(node) { it.parent }.firstOrNull { it.type in declarationTypes }
                ?: return 0
        return getLineIndent(tree.source, decl.startLine)
    }

    private fun computeDesiredIndent(
        tree: AdapterTree,
        prevLineIndex: Int,
        prevIndent: Int,
        indentSize: Int,
    ): Int {
        val prevLineText = tree.source.split("\n").getOrNull(prevLineIndex) ?: return prevIndent
        val lastNonSpace = prevLineText.indexOfLast { !it.isWhitespace() }
        if (lastNonSpace < 0) return prevIndent

        val node = tree.nodeAt(prevLineIndex, lastNonSpace) ?: return prevIndent

        val ancestor =
            generateSequence(node) { it.parent }.firstOrNull { it.type in indentParentTypes }

        return if (ancestor != null) {
            val ownerLine = ancestor.parent?.startLine ?: ancestor.startLine
            getLineIndent(tree.source, ownerLine) + indentSize
        } else {
            prevIndent
        }
    }

    private fun getLineIndent(
        source: String,
        lineNumber: Int,
    ): Int {
        val lines = source.split("\n")
        if (lineNumber < 0 || lineNumber >= lines.size) return 0
        return lines[lineNumber].takeWhile { it == ' ' }.length
    }

    private fun makeIndentEdit(
        line: Int,
        currentIndent: Int,
        desiredIndent: Int,
    ): TextEdit =
        TextEdit(
            range =
                Range(
                    start = Position(line, 0),
                    end = Position(line, currentIndent),
                ),
            newText = " ".repeat(desiredIndent),
        )

    private fun summarizeLine(text: String): String = text.replace("\t", "\\t").take(80)
}
