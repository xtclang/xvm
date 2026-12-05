package org.xvm.lsp.heap

import java.util.Locale

/**
 * What one root of a heap report holds ([HeapRoot]): each object counted once, for the first root that reaches it, in
 * the roots' order. A walk of the caches ([HeapWalk]) estimates the sizes, and a dump's analysis measures them.
 */
data class RootTally(
    val folder: String,
    val module: String,
    val cache: String,
    /** The objects that it holds. */
    val objects: Long = 0,
    /** Their size in bytes, each object's own: estimated by a walk, measured in a dump. */
    val bytes: Long = 0,
    /** The bytes that it alone keeps alive, its retained size, which a dump tells; null for a walk, which cannot. */
    val retained: Long? = null,
    /** Its constant pools. */
    val pools: Long = 0,
    /** The constants of its pools, as `ConstantPool.size()` counts them. */
    val constants: Long = 0,
    /** Its structures, by the class of the component, such as `ClassStructure` or `MethodStructure`. */
    val structures: Map<String, Long> = emptyMap(),
    /** Its syntax tree nodes. */
    val astNodes: Long = 0,
    /** The trees among its syntax tree nodes: the nodes without a parent, such as a source file's statement block. */
    val astTrees: Long = 0,
    /** Its compiler sources, each a source file's text as the compiler reads it. */
    val sources: Long = 0,
    /** Its byte arrays: the artifacts, the module files and the structures' unread children among them. */
    val byteArrays: Long = 0,
    /** The size of its byte arrays in bytes. */
    val byteArrayBytes: Long = 0,
    /** The references from its objects into objects that an earlier root holds, by that root's index: what they share. */
    val shares: Map<Int, Long> = emptyMap(),
) {
    /** How the report names this root: its folder, module and cache, the empty ones left out. */
    val label: String get() = listOf(folder, module, cache).filter(String::isNotEmpty).joinToString(" / ")
}

/** The objects of one class that the roots hold, and their size. */
data class ClassTally(
    val name: String,
    val objects: Long,
    val bytes: Long,
)

/**
 * A heap report: what each root holds, in the roots' order, which is by workspace folder, then module, then cache, and
 * the classes whose objects take the most of it. [text] is the report as the server logs and writes it.
 */
class HeapReport(
    /** What the report is of: a walk of the caches, or a dump's analysis. */
    val title: String,
    /** How it counted and sized, and what it could not see, a line each. */
    val notes: List<String>,
    val roots: List<RootTally>,
    /** The classes whose objects take the most of what the roots hold, largest first. */
    val classes: List<ClassTally>,
) {
    val objects: Long get() = roots.sumOf { it.objects }

    val bytes: Long get() = roots.sumOf { it.bytes }

    /** The report's totals on one line, as the response to `xtc/heapReport` carries it. */
    val summary: String
        get() =
            "${count(objects)} objects, ${size(bytes)} in ${roots.size} roots; " +
                "${count(roots.sumOf { it.constants })} constants in ${count(roots.sumOf { it.pools })} pools; " +
                "${count(roots.sumOf { it.structures.values.sum() })} structures; " +
                "${count(roots.sumOf { it.astNodes })} AST nodes in ${count(roots.sumOf { it.astTrees })} trees; " +
                "${count(roots.sumOf { it.byteArrays })} byte arrays, ${size(roots.sumOf { it.byteArrayBytes })}"

    /** The report as plain text: its notes, its totals, the table of its roots, then its top lists. */
    fun text(): String =
        buildString {
            appendLine(title)
            notes.forEach { appendLine("  $it") }
            appendLine()
            appendLine("Totals: $summary")
            appendLine()
            table(this)
            largest(this)
            structures(this)
            shared(this)
            if (classes.isNotEmpty()) {
                appendLine()
                appendLine("Largest classes")
                classes.forEach { appendLine("  %-80s %12s objects %10s".format(it.name, count(it.objects), size(it.bytes))) }
            }
        }

    /** The roots by folder, then module, then cache, a line each with its counts, and its number, which the lists use. */
    private fun table(out: StringBuilder) {
        val columns = allColumns.filter { it.header != RETAINED || roots.any { root -> root.retained != null } }
        val width = (roots.maxOfOrNull { it.cache.length + 4 } ?: 0).coerceIn(NAME_WIDTH, MAX_NAME_WIDTH)
        out.appendLine(" ".repeat(width) + columns.joinToString("") { it.header.padStart(it.width) })
        var folder: String? = null
        var module: String? = null
        roots.forEachIndexed { index, root ->
            if (root.folder != folder) out.appendLine(root.folder)
            if (root.module.isNotEmpty() && (root.folder != folder || root.module != module)) out.appendLine("  ${root.module}")
            folder = root.folder
            module = root.module
            val name = (if (root.module.isEmpty()) "  " else "    ") + root.cache
            out.appendLine("${name.take(width).padEnd(width)}${columns.joinToString("") { it.cell(root).padStart(it.width) }}  #$index")
        }
    }

    private fun largest(out: StringBuilder) {
        val top =
            roots
                .withIndex()
                .filter { it.value.objects > 0 }
                .sortedByDescending { it.value.bytes }
                .take(TOP)
        if (top.isEmpty()) return
        out.appendLine()
        out.appendLine("Largest roots")
        top.forEach { (index, root) ->
            val retained = root.retained?.let { ", retains ${size(it)}" }.orEmpty()
            out.appendLine("  ${size(root.bytes).padStart(SIZE_WIDTH)}$retained  #$index ${root.label}")
        }
    }

    private fun structures(out: StringBuilder) {
        val held = roots.withIndex().filter { it.value.structures.isNotEmpty() }
        if (held.isEmpty()) return
        out.appendLine()
        out.appendLine("Structures by kind")
        held.forEach { (index, root) ->
            val kinds = root.structures.entries.joinToString { (kind, number) -> "${count(number)} $kind" }
            out.appendLine("  #$index ${root.label}: $kinds")
        }
    }

    /** The references from each root into an earlier root's objects, whose size is counted for the earlier root. */
    private fun shared(out: StringBuilder) {
        val sharing = roots.withIndex().filter { it.value.shares.isNotEmpty() }
        if (sharing.isEmpty()) return
        out.appendLine()
        out.appendLine("Shared: each root's references into objects that an earlier root holds, which count for that root")
        sharing.forEach { (index, root) ->
            val most = root.shares.entries.sortedByDescending { it.value }
            val earlier = most.take(TOP_SHARES).joinToString { (other, number) -> "${count(number)} into #$other ${roots[other].label}" }
            val more = (most.size - TOP_SHARES).takeIf { it > 0 }?.let { ", and into $it more roots" }.orEmpty()
            out.appendLine("  #$index ${root.label}: $earlier$more")
        }
    }

    companion object {
        private const val NAME_WIDTH = 28
        private const val MAX_NAME_WIDTH = 48
        private const val SIZE_WIDTH = 11
        private const val TOP = 10
        private const val TOP_SHARES = 4
        private const val KB = 1024.0
        private const val RETAINED = "retained"
        private val UNITS = listOf("KB", "MB", "GB")

        /** A column of the table: its header, its width, and its cell of each root. */
        private class Column(
            val header: String,
            val width: Int,
            val cell: (RootTally) -> String,
        )

        @Suppress("MagicNumber")
        private val allColumns =
            listOf(
                Column("objects", 12) { count(it.objects) },
                Column("size", SIZE_WIDTH) { size(it.bytes) },
                Column(RETAINED, SIZE_WIDTH) { root -> root.retained?.let(::size).orEmpty() },
                Column("constants (pools)", 19) { "${count(it.constants)} (${it.pools})" },
                Column("structures", 12) { count(it.structures.values.sum()) },
                Column("AST (trees)", 15) { "${count(it.astNodes)} (${it.astTrees})" },
                Column("sources", 9) { count(it.sources) },
                Column("byte[] (size)", 21) { "${count(it.byteArrays)} (${size(it.byteArrayBytes)})" },
                Column("shared", 10) { root ->
                    root.shares.values
                        .sum()
                        .takeIf { it > 0 }
                        ?.let(::count)
                        .orEmpty()
                },
            )

        /** [number] with thousands separators, as in 1,234,567. */
        @JvmStatic
        fun count(number: Long): String = "%,d".format(Locale.ROOT, number)

        /** [bytes] in B, KB, MB or GB, of 1024 each. */
        @JvmStatic
        fun size(bytes: Long): String {
            if (bytes < KB) return "$bytes B"
            var value = bytes / KB
            var unit = 0
            while (value >= KB && unit < UNITS.lastIndex) {
                value /= KB
                unit++
            }
            return "%.1f %s".format(Locale.ROOT, value, UNITS[unit])
        }
    }
}
