package org.xvm.lsp.mcp

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import kotlin.random.Random

/**
 * The line diff of the edit tools' answers ([lineDiff]): its hunks make the new text of the old one, change no more
 * lines than a shortest diff does, and read as `diff -u`'s, without context; past its bound it gives one hunk.
 */
class HunkTest {
    @Test
    fun `the hunks are those of diff -u without context`() {
        val hunks = lineDiff(listOf("a", "b", "c", "d"), listOf("a", "x", "c", "d", "e"))
        assertThat(hunks.joinToString("") { it.text(80) }).isEqualTo("@@ -2 +2 @@\n-b\n+x\n@@ -4,0 +5 @@\n+e\n")
        assertThat(lineDiff(listOf("a", "b", "c"), listOf("c")).joinToString("") { it.text(80) }).isEqualTo("@@ -1,2 +0,0 @@\n-a\n-b\n")
        assertThat(lineDiff(listOf("same"), listOf("same"))).isEmpty()
        assertThat(lineDiff(listOf("x".repeat(10)), listOf("y")).single().text(4)).isEqualTo("@@ -1 +1 @@\n-xxx…\n+y\n")
    }

    @Test
    fun `the hunks make the new text of the old one, with the fewest lines changed`() {
        // a fixed seed, so that every run checks the same texts
        val random = Random(1162)
        repeat(2000) {
            val before = List(random.nextInt(13)) { "${'a' + random.nextInt(4)}" }
            val after = List(random.nextInt(13)) { "${'a' + random.nextInt(4)}" }
            val hunks = lineDiff(before, after)
            assertThat(applied(before, hunks)).`as`("%s to %s", before, after).isEqualTo(after)
            assertThat(hunks.sumOf { it.removed.size + it.added.size })
                .`as`("%s to %s", before, after)
                .isEqualTo(before.size + after.size - 2 * common(before, after))
        }
    }

    @Test
    fun `a diff of more lines than its bound is one hunk between the lines that both texts start and end with`() {
        // a shortest diff would keep the line in the middle too
        fun text(name: String) = listOf("first") + List(600) { if (it == 300) "middle" else "$name $it" } + "last"
        val before = text("old")
        val after = text("new")
        val hunk = lineDiff(before, after).single()
        assertThat(hunk.before).isEqualTo(1)
        assertThat(hunk.removed).hasSize(600)
        assertThat(hunk.added).hasSize(600)
        assertThat(applied(before, listOf(hunk))).isEqualTo(after)
    }

    /** [before] with [hunks] applied, each in turn. */
    private fun applied(
        before: List<String>,
        hunks: List<Hunk>,
    ): List<String> =
        buildList {
            val end =
                hunks.fold(0) { next, hunk ->
                    assertThat(hunk.removed).isEqualTo(before.subList(hunk.before, hunk.before + hunk.removed.size))
                    addAll(before.subList(next, hunk.before))
                    addAll(hunk.added)
                    hunk.before + hunk.removed.size
                }
            addAll(before.subList(end, before.size))
        }

    /** The length of the longest common subsequence of [a] and [b], by the textbook table. */
    private fun common(
        a: List<String>,
        b: List<String>,
    ): Int {
        val table = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) {
            for (j in b.indices.reversed()) {
                table[i][j] = if (a[i] == b[j]) table[i + 1][j + 1] + 1 else maxOf(table[i + 1][j], table[i][j + 1])
            }
        }
        return table[0][0]
    }
}
