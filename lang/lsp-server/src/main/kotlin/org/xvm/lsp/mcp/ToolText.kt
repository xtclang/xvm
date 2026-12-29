package org.xvm.lsp.mcp

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** The most characters of a tool's answer, below a host's warning for a long result. */
internal const val TEXT_LIMIT = 20_000

/** The most characters of a source line that an answer shows. */
internal const val SOURCE_LINE_LIMIT = 160

/** The most characters of a compiler's message that an answer shows. */
internal const val MESSAGE_LIMIT = 300

/**
 * The leading items whose lengths, as [length] has them, together fit in [room], made only as far as that. With [first],
 * the first is kept even when it alone does not fit, so that the answer always has one.
 */
internal fun <T> Sequence<T>.fitting(
    room: Int,
    first: Boolean = false,
    length: (T) -> Int,
): List<T> =
    buildList {
        var used = 0
        for (item in this@fitting) {
            used += length(item)
            if (used > room && !(first && isEmpty())) break
            add(item)
        }
    }

/**
 * This to the millisecond, as an answer and the log show it: `52ms` or `1.5s` in every locale, as `toString` with a number
 * of decimals does not.
 */
internal fun Duration.rounded(): Duration = inWholeMilliseconds.milliseconds

/** The text, or its first [limit] characters with an ellipsis as the last when it is longer. */
internal fun String.cut(limit: Int): String = if (length <= limit) this else take(limit - 1) + "…"
