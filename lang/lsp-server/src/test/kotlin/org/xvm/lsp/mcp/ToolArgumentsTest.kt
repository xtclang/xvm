package org.xvm.lsp.mcp

import com.google.gson.JsonParser
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

/** A tool's arguments, each declared once: the schema that a client is given, and what a call reads by them. */
class ToolArgumentsTest {
    private enum class Size { SMALL, LARGE }

    private object Sample : ToolArguments() {
        val name by text("Its name.")
        val note by text("A note.").optional()
        val paths by strings("Its files.").default(emptyList())
        val count by integer(1..9, "How many.").default(3)
        val size by choice<Size>("How large.").default(Size.LARGE)
        val weight by choice(mapOf("light" to 1, "heavy" to 100), "How heavy.").optional()
        val typed by text("Typed text.", blank = true).optional()
        val open by flag("Whether it is open.").default(false)
        val aliases by strings("Its other names.", min = 1).optional()
        val line by integer(1..Int.MAX_VALUE, "A line.").optional()
        val parts by objects(Part, "Its parts.").optional()
    }

    private object Part : ToolArguments() {
        val id by text("The part's name.")
    }

    @Test
    fun `the schema says each argument's type, limits, default and description, and which a call must give`() {
        assertThat(Sample.schema()).isEqualTo(
            JsonParser.parseString(
                """
                {
                  "type": "object",
                  "properties": {
                    "name": {"type": "string", "pattern": "\\S", "description": "Its name."},
                    "note": {"type": "string", "pattern": "\\S", "description": "A note."},
                    "paths": {"type": "array", "items": {"type": "string"}, "description": "Its files.", "default": []},
                    "count": {"type": "integer", "minimum": 1, "maximum": 9, "description": "How many.", "default": 3},
                    "size": {"type": "string", "enum": ["small", "large"], "description": "How large.", "default": "large"},
                    "weight": {"type": "string", "enum": ["light", "heavy"], "description": "How heavy."},
                    "typed": {"type": "string", "description": "Typed text."},
                    "open": {"type": "boolean", "description": "Whether it is open.", "default": false},
                    "aliases": {"type": "array", "items": {"type": "string"}, "minItems": 1, "description": "Its other names."},
                    "line": {"type": "integer", "minimum": 1, "description": "A line."},
                    "parts": {
                      "type": "array",
                      "items": {
                        "type": "object",
                        "properties": {"id": {"type": "string", "pattern": "\\S", "description": "The part's name."}},
                        "required": ["id"],
                        "additionalProperties": false
                      },
                      "description": "Its parts."
                    }
                  },
                  "required": ["name"],
                  "additionalProperties": false
                }
                """,
            ),
        )
        assertThat(NoArguments.schema()).isEqualTo(
            JsonParser.parseString("""{"type": "object", "properties": {}, "additionalProperties": false}"""),
        )
    }

    @Test
    fun `a call reads what it gives, the default of what it does not, and is told what an argument takes`() {
        val given = call("""{"name": "a", "note": "b", "paths": ["c"], "count": 9.0, "size": "small", "weight": "heavy"}""")
        assertThat(listOf(given[Sample.name], given[Sample.note], given[Sample.paths], given[Sample.count]))
            .containsExactly("a", "b", listOf("c"), 9)
        assertThat(given[Sample.size]).isEqualTo(Size.SMALL)
        assertThat(given[Sample.weight]).isEqualTo(100)

        val more = call("""{"typed": "", "open": true, "aliases": ["d"], "line": 7, "parts": [{"id": "e"}]}""")
        assertThat(listOf(more[Sample.typed], more[Sample.open], more[Sample.aliases], more[Sample.line, 1..7]))
            .containsExactly("", true, listOf("d"), 7)
        assertThat(more[Sample.parts]?.map { it[Part.id] }).containsExactly("e")

        // a client may give null for what it leaves out
        listOf(call("{}"), call("""{"name": null, "note": null, "paths": null, "count": null, "size": null, "weight": null}""")).forEach {
            assertThat(listOf(it[Sample.note], it[Sample.paths], it[Sample.count], it[Sample.size], it[Sample.weight]))
                .containsExactly(null, emptyList<String>(), 3, Size.LARGE, null)
            assertThatThrownBy { it[Sample.name] }.isInstanceOf(ToolError::class.java).hasMessage("`name` is missing")
        }

        val wrong = call("""{"name": " ", "paths": ["c", 1], "count": 2.5, "size": "SMALL", "weight": 1, "aliases": [], "line": 0}""")
        mapOf(
            Sample.name to "`name` is text that is not blank, not \" \"",
            Sample.paths to "`paths` is a list of strings, not [\"c\",1]",
            Sample.count to "`count` is an integer from 1 to 9, not 2.5",
            Sample.size to "`size` is one of `small`, `large`, not \"SMALL\"",
            Sample.weight to "`weight` is one of `light`, `heavy`, not 1",
            Sample.aliases to "`aliases` is a list of at least 1 string, not []",
            Sample.line to "`line` is an integer of 1 or more, not 0",
        ).forEach { (argument, message) ->
            assertThatThrownBy { wrong[argument] }.isInstanceOf(ToolError::class.java).hasMessage(message)
        }
        val others = call("""{"typed": 1, "open": "yes", "aliases": [], "line": 0, "parts": [{"id": "e", "size": 1}]}""")
        mapOf(
            Sample.typed to "`typed` is text, not 1",
            Sample.open to "`open` is true or false, not \"yes\"",
            Sample.aliases to "`aliases` is a list of at least 1 string, not []",
            Sample.line to "`line` is an integer of 1 or more, not 0",
            Sample.parts to "Unknown arguments `size`: it takes `id`",
        ).forEach { (argument, message) ->
            assertThatThrownBy { others[argument] }.isInstanceOf(ToolError::class.java).hasMessage(message)
        }
        // the file that a call names has fewer lines than the schema can say
        assertThatThrownBy { more[Sample.line, 1..6] }.hasMessage("`line` is an integer from 1 to 6, not 7")
        assertThat(call("{}")[Sample.line, 1..6]).isNull()
    }

    @Test
    fun `an argument given as its default is not one that the call sets`() {
        val call = call("""{"count": 3, "size": "small", "note": null, "weight": "light", "paths": []}""")
        assertThat(listOf(Sample.count, Sample.size, Sample.note, Sample.weight, Sample.paths, Sample.open).filter(call::sets))
            .containsExactly(Sample.size, Sample.weight)
    }

    private fun call(arguments: String) = ToolCall(JsonParser.parseString(arguments).asJsonObject) { _, _, _ -> }
}
