package org.xtclang.tooling

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The consistency of the language model that the editors' grammars are generated from. The grammars are tested where they
 * are used: IntelliJ's TextMate engine and tree-sitter's parser load them in the plugin's and the language server's tests.
 */
class LanguageModelTest {
    private val model = xtcLanguage

    @Test
    fun `operators bind in the order of the language`() {
        val loosestFirst = listOf("=", "?:", "||", "&&", "==", "<", "+", "*", ".")
        val precedences = loosestFirst.map { symbol -> model.operators.single { it.symbol == symbol }.precedence }

        assertEquals(precedences.distinct().sorted(), precedences, "The precedences of $loosestFirst")
    }

    @Test
    fun `every operator has a precedence in range`() {
        assertEquals(emptyList(), model.operators.filter { it.precedence !in 0..15 })
    }

    @Test
    fun `no operator is there twice`() {
        assertNoDuplicates(model.operators.map { it.symbol })
    }

    @Test
    fun `no concept is there twice`() {
        assertNoDuplicates(model.concepts.map { it.name })
    }

    @Test
    fun `every concept's parent is a concept`() {
        val names = model.concepts.map { it.name }.toSet()

        assertEquals(emptyList(), model.concepts.filter { concept -> concept.parentConcept?.let { it !in names } ?: false })
    }

    private fun assertNoDuplicates(names: List<String>) {
        assertTrue(names.isNotEmpty())
        assertEquals(
            emptySet(),
            names
                .groupingBy { it }
                .eachCount()
                .filterValues { it > 1 }
                .keys,
        )
    }
}
