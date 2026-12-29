package org.xvm.lsp.mcp

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.McpMode
import org.xvm.lsp.server.PackagedServer
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * Every tool of the MCP server, called over standard input and output from the packaged server, as an agent calls it: the
 * rows AG1 to AG22 of the manual test plan, on the module `Shop` that its reader copies. Standard output stays the
 * protocol's through all of them, builds, tests, programs that print and edits, with the logging sent there too.
 */
@Tag("compiler-stdio")
@McpMode
class PackagedToolsTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `each tool answers as the manual test plan says, on its module`() {
        val workspace = Files.createDirectory(directory.resolve("workspace"))
        val shop = workspace.resolve("Shop.x")
        val source = Path.of(System.getProperty("xtc.lsp.shop")).readText()
        shop.writeText(source)
        val groups = ToolGroup.entries.joinToString(",") { it.flag }
        val logging = Files.writeString(directory.resolve("logback-stdout.xml"), PackagedServer.LOGGING_TO_STDOUT)
        val arguments = listOf("--tools=$groups", "$workspace")
        PackagedMcp(directory, arguments, listOf("-Dlogback.configurationFile=$logging")).use { server ->
            val called = LinkedHashSet<String>()

            fun answer(
                tool: String,
                arguments: String = "{}",
            ): String = server.text(tool, arguments).also { called += tool }

            // what only reads
            assertThat(answer(XTC_DIAGNOSTICS)).startsWith("No errors or warnings in the workspace, in 1 file compiled.")
            assertThat(answer(XTC_STATUS)).contains("State: ready.", "Modules (1):\n  Shop  Shop.x\n")
            assertThat(answer(XTC_SEARCH, """{"query": "total"}""")).contains(".\n  Shop:total  method  Shop.x:13\n")
            assertThat(answer(XTC_DESCRIBE, """{"symbol": "Shop:total"}""")).contains("The sum of the prices of the items.", "return sum;")
            assertThat(answer(XTC_REFERENCES, """{"symbol": "Shop:total"}""")).contains("  22:19  ", "  28:32  ")
            assertThat(
                answer(XTC_OUTLINE, """{"path": "Shop.x"}"""),
            ).contains(
                "    Priced  interface  line 4\n      price  property  line 5  Int\n",
                "    total  method  line 13  Int (Priced[] items)\n",
            )
            assertThat(
                answer(XTC_HIERARCHY, """{"symbol": "Shop:total", "direction": "callers"}"""),
            ).contains("  average  method", "  run  method")
            assertThat(answer(XTC_IMPLEMENTATIONS, """{"symbol": "Shop:Priced"}""")).contains("  8:11  const Book", "  10:11  const Pen")
            assertThat(answer(XTC_MEMBERS, """{"symbol": "Shop:Pen"}""")).contains("  Int64 price\n", "(from ecstasy:Const)")
            assertThat(answer(XTC_INFERRED_TYPES, """{"path": "Shop.x"}""")).contains("  22:16  sum: Int ")
            assertThat(answer(XTC_DOCS, """{"code": "COMPILER-43"}""")).startsWith("COMPILER-43: Type mismatch: ")
            assertThat(
                answer(XTC_CHECK_SNIPPET, """{"source": "Int x = \"text\";"}"""),
            ).contains("  1:9  error  COMPILER-43  Type mismatch: ")
            assertThat(answer(XTC_DISASSEMBLE, """{"module": "Shop", "method": "average"}""")).contains("average(Array<Shop:Priced>)\n[0] ")

            // what runs the module; each wait is a bound for a hung program, longer than any machine needs
            assertThat(answer(XTC_BUILD)).startsWith("The build succeeded: 1 module.")
            assertThat(answer(XTC_TEST)).startsWith("Tests of `Shop`: 1 passed, 1 failed, in ").contains("✗ shouldFail  Shop.x:38\n")
            assertThat(answer(XTC_RUN, """{"module": "Shop", "input": "Ann\n", "wait": $HUNG}"""))
                .startsWith("`Shop` ended with the exit code 0.")
                .contains("total 32\n", "hello Ann\n")
            val stopped =
                answer(
                    XTC_DEBUG,
                    """{"module": "Shop", "tests": ["shouldFail"], "breakpoints": [{"path": "Shop.x", "line": 23}], "wait": $HUNG}""",
                )
            assertThat(stopped).startsWith("`Shop` stopped at a breakpoint, in `Shop.average`, Shop.x:23.").contains("  sum: Int = 2\n")
            val id = checkNotNull(UUID.find(stopped)).value
            assertThat(
                answer(XTC_EVALUATE, """{"debugId": "$id", "expressions": ["items.size"], "run": true}"""),
            ).contains("items.size: Int = 1")
            assertThat(answer(XTC_DEBUG, """{"debugId": "$id", "action": "stop"}""")).startsWith("`Shop` was stopped.\n")

            // what writes files
            assertThat(shop).hasContent(source)
            answer(XTC_FIX, """{"path": "Shop.x", "line": 21, "title": "Generate documentation comment"}""")
            assertThat(shop).content().contains("     * @param items TODO\n     * @return TODO\n     */\n    Int average(")
            shop.writeText(source.replace("        Int sum = 0;", "      Int sum = 0;"))
            answer(XTC_FORMAT, """{"paths": ["Shop.x"]}""")
            assertThat(shop).hasContent(source)
            answer(XTC_RENAME, """{"symbol": "Shop:total", "newName": "sumOf"}""")
            assertThat(shop).hasContent(source.replace("total(", "sumOf("))
            assertThat(answer(XTC_NEW_PROJECT, """{"path": "Demo"}""")).startsWith("Created the application project `Demo`")
            assertThat(workspace.resolve("Demo/src/main/x/Demo.x")).exists()
            assertThat(answer(XTC_STATUS)).contains("  Demo  Demo/src/main/x/Demo.x\n")

            val tools = server.request("tools/list").getAsJsonArray("tools").map { it.asJsonObject["name"].asString }
            assertThat(called).containsExactlyInAnyOrderElementsOf(tools)

            // a modern request on the legacy client's stream is served as modern
            val modern = server.call(XTC_STATUS, meta = """, "_meta": $MODERN_META""")
            assertThat(modern["resultType"].asString).isEqualTo("complete")
            assertThat(modern.text()).contains("State: ready.")

            // every line is a JSON-RPC message, of which the program's and the tests' prints, and the log, are no part
            val messages = server.end()
            assertThat(messages).allSatisfy { assertThat(it["jsonrpc"].asString).describedAs("$it").isEqualTo("2.0") }
            assertThat(messages.mapNotNull { it["id"]?.asInt }).isEqualTo((1..server.requests).toList())
            assertThat(server.errors()).contains("Ecstasy MCP server v", "the language server is ready over")
        }
    }

    private companion object {
        /** An hour, in seconds, the longest that a tool waits. */
        const val HUNG = 3600

        /** A modern request's `_meta`: the revision and the client's capabilities. */
        const val MODERN_META =
            """{"io.modelcontextprotocol/protocolVersion": "2026-07-28", "io.modelcontextprotocol/clientCapabilities": {}}"""

        val UUID = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
    }
}
