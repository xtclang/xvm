package org.xvm.lsp.mcp

import com.google.gson.JsonParser
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.adapter.Adapter
import org.xvm.lsp.adapter.CompilerTestSupport
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.testing.awaited
import java.nio.file.Files
import java.nio.file.Path

/**
 * The workspace's tools, as a model calls them: `xtc_status` says what the server is and has found, without waiting for
 * a start that still runs, `xtc_diagnostics` lists the problems of the files on disk, most severe first, and
 * `xtc_search` the declarations of the workspace and the XDK by their qualified names, which `xtc_describe` and
 * `xtc_references` take, each narrowed by its arguments, with a tool error for an argument that it cannot take, a name
 * that names nothing, or a server that could not start.
 */
class WorkspaceToolsTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `the tools report a folder's modules and problems, narrowed by their arguments`() {
        CompilerTestSupport.configure()
        write("Broken.x", "module Broken {\n    void run() {\n        Int n = \"text\";\n        String s = 3;\n    }\n}\n")
        write("lib/Good.x", "module Good {\n    /** The answer. */\n    Int answer() = 42;\n\n    Int twice() = answer() * 2;\n}\n")
        McpWorkspace(listOf(directory.toFile().canonicalFile)) { XdkAdapter() }.use { workspace ->
            val tools = tools(workspace)
            assertThat(
                tools.keys,
            ).containsExactly(
                "xtc_status",
                "xtc_diagnostics",
                "xtc_search",
                "xtc_describe",
                "xtc_references",
                "xtc_outline",
                "xtc_docs",
                "xtc_build",
            )
            val readOnly =
                tools.mapValues {
                    it.value
                        .json()["annotations"]
                        .asJsonObject["readOnlyHint"]
                        .asBoolean
                }
            assertThat(readOnly.filterValues { !it }.keys).containsExactly("xtc_build")
            workspace.firstDiagnostics.awaited("the workspace's first diagnostics")

            val status = tools.text("xtc_status")
            assertThat(status).contains("State: ready.", "Modules (2):\n  Broken  Broken.x\n  Good  lib/Good.x\n")

            val all = tools.text("xtc_diagnostics")
            assertThat(all.lines().first()).matches("2 errors.* in 1 file in the workspace\\..*")
            assertThat(all).contains("\nBroken.x\n  3:", "    Int n = \"text\";\n", "  4:", "    String s = 3;\n")
            // a compiler message starts with its code, which the line gives once
            assertThat(all).containsPattern("\\d+:\\d+ error [A-Z]+-\\d+: ").doesNotContainPattern("([A-Z]+-\\d+): \\1:")
            assertThat(tools.text("xtc_diagnostics", """{"paths": ["lib"]}""")).startsWith("No errors or warnings in the given paths.")
            assertThat(tools.text("xtc_diagnostics", """{"severity": "error", "limit": 1}"""))
                .contains("Listed: 1 of 2, most severe first. Narrow with `paths` or `severity`, or raise `limit`.")
                .contains("  3:")
                .doesNotContain("  4:")

            assertThat(tools.error("xtc_diagnostics", """{"severity": "fatal"}"""))
                .isEqualTo("`severity` is one of `error`, `warning`, `information`, `hint`, not \"fatal\"")
            assertThat(tools.error("xtc_diagnostics", """{"limit": 0}""")).isEqualTo("`limit` is an integer from 1 to 1000, not 0")
            assertThat(
                tools.error("xtc_diagnostics", """{"paths": ["../elsewhere"]}"""),
            ).startsWith("`../elsewhere` is outside the workspace folders")
            assertThat(
                tools.error("xtc_diagnostics", """{"paths": ["absent"]}"""),
            ).isEqualTo("`absent` is no file or folder in the workspace")
            assertThat(tools.error("xtc_status", """{"verbose": true}""")).isEqualTo("Unknown arguments `verbose`: it takes none")

            assertThat(tools.text("xtc_search", """{"query": "answer", "scope": "workspace"}"""))
                .isEqualTo("1 symbol for `answer`.\n  Good:answer  method  lib/Good.x:3\n")
            assertThat(tools.text("xtc_search", """{"query": "Good", "kind": "module"}""")).contains("\n  Good  module  lib/Good.x:1\n")
            assertThat(tools.text("xtc_search", """{"query": "Map.getOrDefault", "scope": "libraries"}"""))
                .containsPattern("\n  ecstasy:maps\\.Map\\.getOrDefault  method  \\S*ecstasy/maps/Map\\.x:\\d+\n")
            assertThat(
                tools.text("xtc_search", """{"query": "getOrDefault", "scope": "workspace"}"""),
            ).startsWith("No symbols for `getOrDefault`.")
            assertThat(tools.text("xtc_search", """{"query": "get", "scope": "libraries", "limit": 1}"""))
                .containsPattern("Listed: 1 of \\d+, closest first\\. .*, or raise `limit`\\.")
            assertThat(tools.error("xtc_search")).isEqualTo("`query` is missing")
            assertThat(tools.error("xtc_search", """{"query": "x", "kind": "field"}"""))
                .isEqualTo("`kind` is one of `module`, `package`, `type`, `method`, `property`, not \"field\"")

            assertThat(tools.text("xtc_describe", """{"symbol": "Good:answer"}"""))
                .startsWith("\nGood:answer  method  lib/Good.x:3\n")
                .contains("The answer.", "\nSource:\n  3      Int answer() = 42;\n")
                .doesNotContain("goes on")
            assertThat(tools.text("xtc_describe", """{"symbol": "Map.getOrDefault"}"""))
                .containsPattern("\necstasy:maps\\.Map\\.getOrDefault  method  \\S*ecstasy/maps/Map\\.x:\\d+\n")
                .contains("getOrDefault(")
            // Broken can't use Good's declarations, so its errors leave their references (#1158)
            assertThat(tools.text("xtc_references", """{"symbol": "answer"}""")).isEqualTo(
                "1 reference to `Good:answer` (lib/Good.x:3) in 1 file.\n\nlib/Good.x\n  5:19  Int twice() = answer() * 2;\n",
            )
            assertThat(tools.text("xtc_references", """{"symbol": "Good:twice", "at": "lib/Good.x:5"}"""))
                .isEqualTo("No references to `Good:twice` (lib/Good.x:5).")
            assertThat(tools.error("xtc_references", """{"symbol": "answer", "at": "lib/Good.x:4"}"""))
                .isEqualTo("No declaration named `answer` is at `lib/Good.x:4`; those named so are at:\n  lib/Good.x:3")

            val tree = "\nlib/Good.x\n  Good  module  line 1\n    answer  method  line 3\n    twice  method  line 5\n"
            assertThat(tools.text("xtc_outline", """{"path": "lib/Good.x"}""")).isEqualTo("Outline of `lib/Good.x`, to depth 3.\n$tree")
            assertThat(tools.text("xtc_outline", """{"path": "lib"}""")).isEqualTo("Outline of `lib`, to depth 3.\n$tree")
            assertThat(tools.text("xtc_outline", """{"module": "Good", "depth": 1}""")).isEqualTo(
                "Outline of module `Good` (lib/Good.x), to depth 1.\n\nlib/Good.x\n  Good  module  line 1  +2 members\n",
            )
            assertThat(
                tools.error("xtc_outline", """{"path": "lib/Good.x", "module": "Good"}"""),
            ).isEqualTo("Give `path` or `module`, one of the two.")
            assertThat(
                tools.error("xtc_outline", """{"module": "Bad"}"""),
            ).isEqualTo("No module of the workspace is named `Bad`; its modules: Broken, Good.")

            // an edit on disk, which no watcher reports, shows in the next description
            write("lib/Good.x", "module Good {\n    /** The new answer. */\n    Int answer() = 43;\n}\n")
            assertThat(tools.text("xtc_describe", """{"symbol": "Good:answer"}""")).contains("The new answer.", "Int answer() = 43;")
            assertThat(tools.error("xtc_describe", """{"symbol": "Good:answe"}""")).isEqualTo(
                "No declaration is named `Good:answe`; near matches: `Good:answer`. " +
                    "xtc_search finds declarations by name, and lists each by the name that `symbol` takes.",
            )

            // a module builds alone, compiled again with rebuild, and else reused from the compile before; the workspace
            // fails with Broken's errors, one line each
            assertThat(tools.text("xtc_build", """{"module": "Good", "rebuild": true}"""))
                .isEqualTo("The build succeeded: 1 module.\n  ✓ Good  build/xtc/embedded/lib/Good.xtc\n")
            assertThat(tools.text("xtc_build", """{"module": "Good"}"""))
                .isEqualTo(
                    "The build succeeded: 1 module.\n  ✓ Good  build/xtc/embedded/lib/Good.xtc, reused: an earlier compile had the same sources\n",
                )
            assertThat(tools.text("xtc_build"))
                .startsWith("The build failed: 1 of 2 modules did not compile.\n  ✗ Broken\n  ✓ Good  ")
                .contains("\n2 errors:\n  Broken.x:3:17 error ", "\n  Broken.x:4:20 error ")
                .endsWith("\nxtc_diagnostics lists the problems with their source lines.\n")
            assertThat(tools.text("xtc_build", """{"folder": "."}""")).startsWith("The build failed: 1 of 2 modules did not compile.\n")
            assertThat(
                tools.error("xtc_build", """{"module": "Bad"}"""),
            ).isEqualTo("No module of the workspace is named `Bad`; its modules: Broken, Good.")
            assertThat(tools.error("xtc_build", """{"folder": "lib"}""")).startsWith("`lib` is no workspace folder; they are ")
            assertThat(tools.error("xtc_build", """{"module": "Good", "folder": "."}"""))
                .isEqualTo("Give `module` or `folder`, or neither for every module.")
            assertThat(tools.error("xtc_build", """{"rebuild": "yes"}""")).isEqualTo("`rebuild` is true or false, not \"yes\"")
        }
    }

    @Test
    fun `xtc_docs lists its topics, gives a topic or the sections that mention a query, and a diagnostic code's message`() {
        val tools = mapOf("xtc_docs" to docsTool())
        assertThat(tools.text("xtc_docs")).contains(
            "\n  notes  ",
            "doc/llm/ecstasy-skill.md, ",
            "\n  language  ",
            "\n  grammar  ",
            "doc/bnf.x, ",
            " rules.\n",
            "\n  cli  ",
            "\n  guide  ",
            "lang/doc/user-guide/, 8 pages, ",
        )
        // a short topic comes whole, without the skill's front matter, which is for its host; a long one as its contents
        assertThat(tools.text("xtc_docs", """{"topic": "notes"}"""))
            .startsWith("`notes`: ")
            .contains("\n# Ecstasy / XDK working notes\n", "\n## Assertions\n")
            .doesNotContain("description:")
        assertThat(tools.text("xtc_docs", """{"topic": "language"}"""))
            .startsWith("Contents of `language`, ")
            .containsPattern(
                "\ndoc/x\\.md\n  Ecstasy: The Language and the XVM  line 1\n  Introduction  line \\d+\n    On Priorities  line \\d+\n",
            )
        assertThat(tools.text("xtc_docs", """{"topic": "grammar"}""")).containsPattern("\n  misc  line \\d+: QualifiedName, Modifiers, ")

        // a rule's name gives the rule first, with the comment above it, and then the rules that use it
        val rule = tools.text("xtc_docs", """{"topic": "grammar", "query": "ArgumentExpression"}""").lines()
        assertThat(rule[0]).matches("\\d+ sections of `grammar` mention `ArgumentExpression`, best first\\.")
        assertThat(rule[2]).matches("grammar  doc/bnf\\.x:\\d+  misc > ArgumentExpression")
        assertThat(rule[4]).startsWith("# note: the \"_\" argument")
        assertThat(rule[5]).isEqualTo("ArgumentExpression")
        // a heading gives its section, before those that only mention its words; a heading in a code block is not one
        val narrowing = tools.text("xtc_docs", """{"query": "null-checking with type narrowing"}""").lines()
        assertThat(
            narrowing[2],
        ).matches("notes  doc/llm/ecstasy-skill\\.md:\\d+  Ecstasy / XDK working notes > Null-checking with type narrowing")
        assertThat(tools.text("xtc_docs", """{"topic": "cli", "query": "Create a library project"}"""))
            .doesNotContain("> Create a library project")
        assertThat(tools.text("xtc_docs", """{"query": "xyzzy plugh"}"""))
            .isEqualTo("No section of the docs mentions `xyzzy plugh`. xtc_docs with no arguments lists the topics.")

        assertThat(tools.text("xtc_docs", """{"code": "lexer-03"}""")).startsWith("LEXER-03: Invalid character: \"{0}\".\n")
        assertThat(
            tools.error("xtc_docs", """{"code": "LEXER-1"}"""),
        ).startsWith("No diagnostic code is `LEXER-1`; those that start so: LEXER-10, ")
        assertThat(tools.error("xtc_docs", """{"code": "NOPE-1"}""")).endsWith(
            "; a code is a family and a number, such as COMPILER-01, of COMPILER, EMB, LAUNCHER, LEXER, PARSER, VERIFY.",
        )
        assertThat(tools.error("xtc_docs", """{"code": "LEXER-03", "query": "x"}"""))
            .isEqualTo("Give `code` alone; `topic` and `query` are for the documents.")
        assertThat(tools.error("xtc_docs", """{"topic": "java"}""")).startsWith("`topic` is one of `notes`, `language`, ")
    }

    @Test
    fun `xtc_status says that the server still starts without waiting for it, and the tools say that it could not start`() {
        val held = HeldAdapter()
        McpWorkspace(listOf(directory.toFile()), held::make).use { workspace ->
            held.asked.awaited("the language server to start making its adapter")
            assertThat(tools(workspace).text("xtc_status")).contains("State: starting, for ")
            held.release.countDown()
        }
        val failing: () -> Adapter = { throw IllegalStateException("no adapter in this test") }
        McpWorkspace(listOf(directory.toFile()), failing).use { workspace ->
            val tools = tools(workspace)
            // the start fails on its own thread; until then the server still starts
            workspace.server.handle { _, _ -> }.awaited("the language server's start to fail")
            assertThat(tools.text("xtc_status")).contains("State: could not start: no adapter in this test.")
            assertThat(tools.error("xtc_diagnostics"))
                .isEqualTo("The language server could not start: no adapter in this test. xtc_status says more.")
        }
    }

    private fun write(
        path: String,
        text: String,
    ) {
        directory.resolve(path).also { Files.createDirectories(it.parent) }.let { Files.writeString(it, text) }
    }

    private companion object {
        fun tools(workspace: McpWorkspace): Map<String, McpTool> =
            workspaceTools(workspace, Implementation(SERVER_NAME, "1")).associateBy { it.name }

        fun Map<String, McpTool>.result(
            name: String,
            arguments: String,
        ): ToolResult = getValue(name).call(ToolCall(JsonParser.parseString(arguments).asJsonObject) { _, _, _ -> })

        fun ToolResult.text(): String = content.filterIsInstance<Content.Text>().single().text

        /** The text of a call of [name] that succeeds. */
        fun Map<String, McpTool>.text(
            name: String,
            arguments: String = "{}",
        ): String = result(name, arguments).also { assertThat(it.isError).describedAs(it.text()).isFalse() }.text()

        /** The text of a call of [name] that is a tool error. */
        fun Map<String, McpTool>.error(
            name: String,
            arguments: String = "{}",
        ): String = result(name, arguments).also { assertThat(it.isError).describedAs(it.text()).isTrue() }.text()
    }
}
