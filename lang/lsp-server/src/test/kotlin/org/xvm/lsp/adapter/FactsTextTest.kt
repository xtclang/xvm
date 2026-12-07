package org.xvm.lsp.adapter

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** [canonicalNames] names alike what two compiles that number it in different orders give alike. */
class FactsTextTest {
    @Test
    fun `two types of the same text are named by what refers to them, whatever order a compile numbers them in`() {
        // List.sorted's and Collection.sorted's Result: one text, no place in the source, and only the type parameters
        // that have them tell them apart (#877)
        fun symbol(index: Int) = "SymbolId(snapshot=0, index=$index)"

        fun type(index: Int) = "TypeId(snapshot=0, index=$index)"

        fun names(
            list: Int,
            collection: Int,
        ): List<String> {
            val texts =
                linkedMapOf(
                    symbol(0) to "Symbol(name=Result, declaration=List.x:632, type=${type(list)})",
                    symbol(1) to "Symbol(name=Result, declaration=Collection.x:799, type=${type(collection)})",
                    type(0) to "Type(displayName=sorted(?)#Result)",
                    type(1) to "Type(displayName=sorted(?)#Result)",
                )
            val names = canonicalNames(texts, emptyMap())
            return listOf(names.getValue(type(list)), names.getValue(type(collection)))
        }
        assertThat(names(list = 1, collection = 0)).isEqualTo(names(list = 0, collection = 1))
    }
}
