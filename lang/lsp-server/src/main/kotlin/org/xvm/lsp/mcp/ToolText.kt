package org.xvm.lsp.mcp

/** The most characters of a tool's answer, below a host's warning for a long result. */
internal const val TEXT_LIMIT = 20_000

/**
 * The leading blocks whose lengths together fit in [room], made only as far as that. With [first], a block that has
 * nothing before it is kept even when it alone does not fit, so that the answer always has one.
 */
internal fun Sequence<String>.fitting(
    room: Int,
    first: Boolean = false,
): List<String> =
    runningFold("" to 0) { (_, used), block -> block to used + block.length }
        .drop(1)
        .takeWhile { (block, used) -> used <= room || (first && used == block.length) }
        .map { (block) -> block }
        .toList()

/** The text, or its first [limit] characters with an ellipsis as the last when it is longer. */
internal fun String.cut(limit: Int): String = if (length <= limit) this else take(limit - 1) + "…"
