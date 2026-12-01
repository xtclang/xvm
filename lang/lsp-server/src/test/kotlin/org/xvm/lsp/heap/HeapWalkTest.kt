package org.xvm.lsp.heap

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.xvm.asm.ErrorList
import org.xvm.compiler.Parser
import org.xvm.compiler.Source

/**
 * What a heap walk counts, and for which root: each object once, for the first root that reaches it, with the later
 * roots' references into it listed as shared. Only counts are checked, never sizes, which are estimates of this JVM.
 */
class HeapWalkTest {
    @Test
    fun `an object that two roots reach counts once, for the first, and the second lists its reference into it`() {
        val shared = ByteArray(SIZE)
        val report =
            HeapWalk(emptyList()).walk(
                listOf(
                    HeapRoot("folder", "first", "cache", listOf(Holder(shared))),
                    HeapRoot("folder", "second", "cache", listOf(Holder(shared))),
                ),
            )

        val (first, second) = report.roots
        assertThat(first.objects).isEqualTo(2)
        assertThat(first.byteArrays).isEqualTo(1)
        assertThat(first.shares).isEmpty()
        assertThat(second.objects).isEqualTo(1)
        assertThat(second.byteArrays).isZero()
        assertThat(second.shares).isEqualTo(mapOf(0 to 1L))
        assertThat(report.objects).isEqualTo(3)
        assertThat(report.bytes).isEqualTo(first.bytes + second.bytes)
        assertThat(report.text()).contains("#1 folder / second / cache: 1 into #0 folder / first / cache")
    }

    @Test
    fun `a service that owns the caches stops the walk, unless a root names it`() {
        val service = Holder(ByteArray(SIZE))
        val report =
            HeapWalk(listOf(service)).walk(
                listOf(
                    HeapRoot("folder", "module", "cache", listOf(Holder(service))),
                    HeapRoot(HeapRoot.REMAINDER, "", "service", listOf(service)),
                ),
            )

        val (cache, rest) = report.roots
        assertThat(cache.objects).isEqualTo(1)
        assertThat(cache.shares).isEmpty()
        assertThat(rest.objects).isEqualTo(2)
        assertThat(rest.byteArrays).isEqualTo(1)
    }

    @Test
    fun `a class stands for its static fields, and the JDK's collections are read through their methods`() {
        val report =
            HeapWalk(emptyList()).walk(
                listOf(
                    HeapRoot("folder", "", "statics", listOf(Statics::class.java)),
                    HeapRoot("folder", "", "map", listOf(Holder(mutableMapOf("key" to ByteArray(SIZE))))),
                ),
            )

        val (statics, map) = report.roots
        // the object itself, through its INSTANCE field, and its array; neither the class nor the enum constant counts
        assertThat(statics.objects).isEqualTo(2)
        assertThat(statics.byteArrays).isEqualTo(1)
        // the holder, the map, its key and its value
        assertThat(map.objects).isEqualTo(4)
        assertThat(map.byteArrays).isEqualTo(1)
    }

    @Test
    fun `a syntax tree counts its nodes, its trees and its source`() {
        val tree = Parser(Source("module M { Int f() = 1; }", "M.x"), ErrorList(1)).parseSource()
        val report = HeapWalk(emptyList()).walk(listOf(HeapRoot("folder", "module", "tree", listOf(tree))))

        val root = report.roots.single()
        assertThat(root.astNodes).isGreaterThan(1)
        assertThat(root.astTrees).isPositive()
        assertThat(root.sources).isEqualTo(1)
    }

    @Test
    fun `a walk whose table is full stops, says so, and holds no more than its limit`() {
        val walk = HeapWalk(emptyList(), limit = LIMIT)
        val report =
            walk.walk(
                listOf(
                    HeapRoot("folder", "first", "cache", listOf(Holder(List(SIZE) { ByteArray(SIZE) }))),
                    HeapRoot("folder", "second", "cache", listOf(Holder(null))),
                ),
            )

        assertThat(walk.tracked).isLessThanOrEqualTo(LIMIT.toInt())
        assertThat(report.notes).anyMatch { it.startsWith("STOPPED") }
        assertThat(report.roots.map { it.objects }).containsExactly(LIMIT - 1, 0L)
    }

    @Test
    fun `an empty walk is an empty report that still renders`() {
        val report = HeapWalk(emptyList()).walk(emptyList())

        assertThat(report.roots).isEmpty()
        assertThat(report.objects).isZero()
        assertThat(report.text()).startsWith(report.title).contains("Totals: 0 objects, 0 B in 0 roots")
    }

    private class Holder(
        val value: Any?,
    )

    private enum class Kind { ONE }

    @Suppress("unused")
    private object Statics {
        val bytes = ByteArray(SIZE)
        val kind = Kind.ONE
        val type = Statics::class.java
    }

    private companion object {
        const val SIZE = 64

        /** A table that holds the holder, its list and one array of the list's. */
        const val LIMIT = 3L
    }
}
