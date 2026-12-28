package org.xvm.lsp.mcp

/**
 * A run of lines that differ between two texts, a hunk of a unified diff without context: the [removed] lines, from the
 * 0-based line [before] of the old text on, and the [added] lines, from the line [after] of the new text on.
 */
internal data class Hunk(
    val before: Int,
    val removed: List<String>,
    val after: Int,
    val added: List<String>,
) {
    /** The hunk as `diff -u` writes it, each line cut at [limit] characters. */
    fun text(limit: Int): String =
        buildString {
            append("@@ -${range(before, removed.size)} +${range(after, added.size)} @@\n")
            removed.forEach { append('-').append(it.cut(limit)).append('\n') }
            added.forEach { append('+').append(it.cut(limit)).append('\n') }
        }

    /** The lines of the new text that it adds, 1-based, as "3" or "3-5"; one that only removes lines, the line after them. */
    val lines: String get() = if (added.size > 1) "${after + 1}-${after + added.size}" else "${after + 1}"

    private companion object {
        /** A hunk header's range: its first line, 1-based, and its count unless that is 1; an empty one names the line before it. */
        fun range(
            start: Int,
            count: Int,
        ): String =
            when (count) {
                0 -> "$start,0"
                1 -> "${start + 1}"
                else -> "${start + 1},$count"
            }
    }
}

/**
 * The hunks that make [after] of [before], each run of lines that differ in order: the fewest lines removed and added
 * (Myers' diff), or, where more than [MAX_CHANGED] lines would be, one hunk of all the lines between their common first
 * and last lines, which is no shortest diff but takes no more time or memory than that.
 */
internal fun lineDiff(
    before: List<String>,
    after: List<String>,
): List<Hunk> {
    val prefix = before.indices.firstOrNull { it >= after.size || before[it] != after[it] } ?: minOf(before.size, after.size)
    val room = minOf(before.size, after.size) - prefix
    val suffix = (0 until room).firstOrNull { before[before.size - 1 - it] != after[after.size - 1 - it] } ?: room
    val old = before.subList(prefix, before.size - suffix)
    val new = after.subList(prefix, after.size - suffix)
    if (old.isEmpty() && new.isEmpty()) return emptyList()
    val kept = shortest(old, new) ?: return listOf(Hunk(prefix, old, prefix, new))
    // between two lines kept in both texts, the lines of the old one are removed and those of the new one added
    return (listOf(Place(-1, -1)) + kept + Place(old.size, new.size))
        .zipWithNext()
        .filter { (from, to) -> to.old - from.old > 1 || to.new - from.new > 1 }
        .map { (from, to) ->
            Hunk(
                prefix + from.old + 1,
                old.subList(from.old + 1, to.old),
                prefix + from.new + 1,
                new.subList(from.new + 1, to.new),
            )
        }
}

/**
 * A place in two texts, by line: the [old] text's and the [new] one's, 0-based, as where a line that both have is in
 * each; or, as a diff's path goes, how many lines of each it has passed.
 */
private data class Place(
    val old: Int,
    val new: Int,
)

/**
 * The lines that a shortest diff from [old] to [new] keeps, in order, by Myers' greedy algorithm, or null where it
 * would remove and add more than [MAX_CHANGED] lines. The furthest reach of each diagonal is kept for each number of
 * lines changed, only on the diagonals that it can reach, so that the memory grows with the square of the lines changed
 * and not with the lengths of the texts. Its inner loop updates the reaches in place, in an array of primitives.
 */
private fun shortest(
    old: List<String>,
    new: List<String>,
): List<Place>? {
    val most = minOf(old.size + new.size, MAX_CHANGED)
    // the furthest index in [old] on each diagonal k, at reach[k + offset]; k - 1 and k + 1 must be in it for each k
    val offset = most + 1
    val reach = IntArray(2 * most + 3)
    val trace = mutableListOf<IntArray>()
    for (changed in 0..most) {
        trace += reach.copyOfRange(offset - changed, offset + changed + 1)
        for (k in -changed..changed step 2) {
            val down = k == -changed || (k != changed && reach[offset + k - 1] < reach[offset + k + 1])
            var x = if (down) reach[offset + k + 1] else reach[offset + k - 1] + 1
            var y = x - k
            while (x < old.size && y < new.size && old[x] == new[y]) {
                x++
                y++
            }
            reach[offset + k] = x
            if (x >= old.size && y >= new.size) return backtracked(trace, Place(old.size, new.size))
        }
    }
    return null
}

/**
 * The lines kept, in order, on the path of the diff whose reaches [trace] holds, which ends at [end]. Going back from
 * it, each step starts where the furthest reach of its diagonal came from ([before]); between two of those places the
 * step changed one line and then kept a run of lines, up to the later place, and before the first one, all lines up to
 * it were kept.
 */
private fun backtracked(
    trace: List<IntArray>,
    end: Place,
): List<Place> =
    ((trace.lastIndex downTo 1).runningFold(end) { at, changed -> before(at, trace[changed], changed) } + Place(0, 0))
        .zipWithNext()
        .asReversed()
        .flatMap { (later, earlier) ->
            val run = minOf(later.old - earlier.old, later.new - earlier.new)
            (run downTo 1).map { Place(later.old - it, later.new - it) }
        }

/**
 * Where the step of the diff's path that reaches [at] with [changed] lines changed starts, by the [reach] of each
 * diagonal from -changed to changed with a line fewer changed: on the diagonal whose reach the step went on from.
 */
private fun before(
    at: Place,
    reach: IntArray,
    changed: Int,
): Place {
    val k = at.old - at.new
    val down = k == -changed || (k != changed && reach[k - 1 + changed] < reach[k + 1 + changed])
    val from = if (down) k + 1 else k - 1
    val old = reach[from + changed]
    return Place(old, old - from)
}

/** The most lines that a diff removes and adds, together, before [lineDiff] makes one hunk of them instead. */
private const val MAX_CHANGED = 1000
