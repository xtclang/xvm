package org.xvm.lsp.mcp

import com.google.gson.JsonParser
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.Slow
import org.xvm.lsp.adapter.Adapter
import org.xvm.lsp.adapter.CompilerTestSupport
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.testing.awaited
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ExecutionException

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
                XTC_STATUS,
                XTC_DIAGNOSTICS,
                XTC_SEARCH,
                XTC_DESCRIBE,
                XTC_REFERENCES,
                XTC_OUTLINE,
                XTC_DOCS,
                XTC_BUILD,
                XTC_TEST,
                XTC_RUN,
            )
            val readOnly =
                tools.mapValues {
                    it.value
                        .json()["annotations"]
                        .asJsonObject["readOnlyHint"]
                        .asBoolean
                }
            assertThat(readOnly.filterValues { !it }.keys).containsExactly(XTC_BUILD, XTC_TEST, XTC_RUN)
            // Claude Code cuts a description at 4,096 characters
            assertThat(tools.filterValues { it.description.length >= 4096 }.keys).isEmpty()
            workspace.firstDiagnostics.awaited("the workspace's first diagnostics")

            val status = tools.text(XTC_STATUS)
            assertThat(status).contains("State: ready.", "Modules (2):\n  Broken  Broken.x\n  Good  lib/Good.x\n")

            val all = tools.text(XTC_DIAGNOSTICS)
            assertThat(all.lines().first()).matches("2 errors.* in 1 file in the workspace\\..*")
            assertThat(all).contains("\nBroken.x\n  3:", "    Int n = \"text\";\n", "  4:", "    String s = 3;\n")
            // a compiler message starts with its code, which the line gives once
            assertThat(all).containsPattern("\\d+:\\d+ error [A-Z]+-\\d+: ").doesNotContainPattern("([A-Z]+-\\d+): \\1:")
            assertThat(tools.text(XTC_DIAGNOSTICS, """{"detail": "concise"}"""))
                .contains("\nBroken.x\n  3:", "  4:")
                .doesNotContain("Int n = \"text\";", "String s = 3;")
            assertThat(tools.text(XTC_DIAGNOSTICS, """{"paths": ["lib"]}""")).startsWith("No errors or warnings in the given paths.")
            assertThat(tools.text(XTC_DIAGNOSTICS, """{"severity": "error", "limit": 1}"""))
                .contains("Listed: 1 of 2, most severe first. Narrow with `paths` or `severity`, or raise `limit`.")
                .contains("  3:")
                .doesNotContain("  4:")

            assertThat(tools.error(XTC_DIAGNOSTICS, """{"severity": "fatal"}"""))
                .isEqualTo("`severity` is one of `error`, `warning`, `information`, `hint`, not \"fatal\"")
            assertThat(tools.error(XTC_DIAGNOSTICS, """{"limit": 0}""")).isEqualTo("`limit` is an integer from 1 to 1000, not 0")
            assertThat(
                tools.error(XTC_DIAGNOSTICS, """{"paths": ["../elsewhere"]}"""),
            ).startsWith("`../elsewhere` is outside the workspace folders")
            assertThat(
                tools.error(XTC_DIAGNOSTICS, """{"paths": ["absent"]}"""),
            ).isEqualTo("`absent` is no file or folder in the workspace")
            assertThat(tools.error(XTC_STATUS, """{"verbose": true}""")).isEqualTo("Unknown arguments `verbose`: it takes none")

            assertThat(tools.text(XTC_SEARCH, """{"query": "answer", "scope": "workspace"}"""))
                .isEqualTo("1 symbol for `answer`.\n  Good:answer  method  lib/Good.x:3\n")
            assertThat(tools.text(XTC_SEARCH, """{"query": "Good", "kind": "module"}""")).contains("\n  Good  module  lib/Good.x:1\n")
            assertThat(tools.text(XTC_SEARCH, """{"query": "Map.getOrDefault", "scope": "libraries"}"""))
                .containsPattern("\n  ecstasy:maps\\.Map\\.getOrDefault  method  \\S*ecstasy/maps/Map\\.x:\\d+\n")
            assertThat(
                tools.text(XTC_SEARCH, """{"query": "getOrDefault", "scope": "workspace"}"""),
            ).startsWith("No symbols for `getOrDefault`.")
            assertThat(tools.text(XTC_SEARCH, """{"query": "get", "scope": "libraries", "limit": 1}"""))
                .containsPattern("Listed: 1 of \\d+, closest first\\. .*, or raise `limit`\\.")
            assertThat(tools.error(XTC_SEARCH)).isEqualTo("`query` is missing")
            assertThat(tools.error(XTC_SEARCH, """{"query": "x", "kind": "field"}"""))
                .isEqualTo("`kind` is one of `module`, `package`, `type`, `method`, `property`, not \"field\"")

            assertThat(tools.text(XTC_DESCRIBE, """{"symbol": "Good:answer"}"""))
                .startsWith("\nGood:answer  method  lib/Good.x:3\n")
                .contains("The answer.", "\nSource:\n  3      Int answer() = 42;\n")
                .doesNotContain("goes on")
            assertThat(tools.text(XTC_DESCRIBE, """{"symbol": "Good:answer", "detail": "concise"}"""))
                .startsWith("\nGood:answer  method  lib/Good.x:3\n")
                .contains("The answer.")
                .doesNotContain("Source:")
            assertThat(tools.error(XTC_DESCRIBE, """{"symbol": "Good:answer", "detail": "short"}"""))
                .isEqualTo("`detail` is one of `concise`, `full`, not \"short\"")
            assertThat(tools.text(XTC_DESCRIBE, """{"symbol": "Map.getOrDefault"}"""))
                .containsPattern("\necstasy:maps\\.Map\\.getOrDefault  method  \\S*ecstasy/maps/Map\\.x:\\d+\n")
                .contains("getOrDefault(")
            // Broken can't use Good's declarations, so its errors leave their references (#1158)
            assertThat(tools.text(XTC_REFERENCES, """{"symbol": "answer"}""")).isEqualTo(
                "1 reference to `Good:answer` (lib/Good.x:3) in 1 file.\n\nlib/Good.x\n  5:19  Int twice() = answer() * 2;\n",
            )
            assertThat(tools.text(XTC_REFERENCES, """{"symbol": "answer", "detail": "concise"}"""))
                .isEqualTo("1 reference to `Good:answer` (lib/Good.x:3) in 1 file.\n  lib/Good.x  5:19\n")
            assertThat(tools.text(XTC_REFERENCES, """{"symbol": "Good:twice", "at": "lib/Good.x:5"}"""))
                .isEqualTo("No references to `Good:twice` (lib/Good.x:5).")
            assertThat(tools.error(XTC_REFERENCES, """{"symbol": "answer", "at": "lib/Good.x:4"}"""))
                .isEqualTo("No declaration named `answer` is at `lib/Good.x:4`; those named so are at:\n  lib/Good.x:3")

            val tree = "\nlib/Good.x\n  Good  module  line 1\n    answer  method  line 3\n    twice  method  line 5\n"
            assertThat(tools.text(XTC_OUTLINE, """{"path": "lib/Good.x"}""")).isEqualTo("Outline of `lib/Good.x`, to depth 3.\n$tree")
            assertThat(tools.text(XTC_OUTLINE, """{"path": "lib"}""")).isEqualTo("Outline of `lib`, to depth 3.\n$tree")
            assertThat(tools.text(XTC_OUTLINE, """{"module": "Good", "depth": 1}""")).isEqualTo(
                "Outline of module `Good` (lib/Good.x), to depth 1.\n\nlib/Good.x\n  Good  module  line 1  +2 members\n",
            )
            assertThat(
                tools.error(XTC_OUTLINE, """{"path": "lib/Good.x", "module": "Good"}"""),
            ).isEqualTo("Give `path` or `module`, one of the two.")
            assertThat(
                tools.error(XTC_OUTLINE, """{"module": "Bad"}"""),
            ).isEqualTo("No module of the workspace is named `Bad`; its modules: Broken, Good.")

            // an edit on disk, which no watcher reports, shows in the next description
            write("lib/Good.x", "module Good {\n    /** The new answer. */\n    Int answer() = 43;\n}\n")
            assertThat(tools.text(XTC_DESCRIBE, """{"symbol": "Good:answer"}""")).contains("The new answer.", "Int answer() = 43;")
            assertThat(tools.error(XTC_DESCRIBE, """{"symbol": "Good:answe"}""")).isEqualTo(
                "No declaration is named `Good:answe`; near matches: `Good:answer`. " +
                    "$XTC_SEARCH finds declarations by name, and lists each by the name that `symbol` takes.",
            )

            // a module builds alone, compiled again with rebuild, and else reused from the compile before; the workspace
            // fails with Broken's errors, one line each
            assertThat(tools.text(XTC_BUILD, """{"module": "Good", "rebuild": true}"""))
                .isEqualTo("The build succeeded: 1 module.\n  ✓ Good  build/xtc/embedded/lib/Good.xtc\n")
            assertThat(tools.text(XTC_BUILD, """{"module": "Good"}"""))
                .isEqualTo(
                    "The build succeeded: 1 module.\n  ✓ Good  build/xtc/embedded/lib/Good.xtc, reused: an earlier compile had the same sources\n",
                )
            assertThat(tools.text(XTC_BUILD))
                .startsWith("The build failed: 1 of 2 modules did not compile.\n  ✗ Broken\n  ✓ Good  ")
                .contains("\n2 errors:\n  Broken.x:3:17 error ", "\n  Broken.x:4:20 error ")
                .endsWith("\n$XTC_DIAGNOSTICS lists the problems with their source lines.\n")
            assertThat(tools.text(XTC_BUILD, """{"folder": "."}""")).startsWith("The build failed: 1 of 2 modules did not compile.\n")
            assertThat(
                tools.error(XTC_BUILD, """{"module": "Bad"}"""),
            ).isEqualTo("No module of the workspace is named `Bad`; its modules: Broken, Good.")
            assertThat(tools.error(XTC_BUILD, """{"folder": "lib"}""")).startsWith("`lib` is no workspace folder; they are ")
            assertThat(tools.error(XTC_BUILD, """{"module": "Good", "folder": "."}"""))
                .isEqualTo("Give `module` or `folder`, or neither for every module.")
            assertThat(tools.error(XTC_BUILD, """{"rebuild": "yes"}""")).isEqualTo("`rebuild` is true or false, not \"yes\"")
        }
    }

    @Test
    fun `xtc_docs lists its topics, gives a topic or the sections that mention a query, and a diagnostic code's message`() {
        val tools = mapOf(XTC_DOCS to docsTool())
        assertThat(tools.text(XTC_DOCS)).contains(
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
        assertThat(tools.text(XTC_DOCS, """{"topic": "notes"}"""))
            .startsWith("`notes`: ")
            .contains("\n# Ecstasy / XDK working notes\n", "\n## Assertions\n")
            .doesNotContain("description:")
        assertThat(tools.text(XTC_DOCS, """{"topic": "language"}"""))
            .startsWith("Contents of `language`, ")
            .containsPattern(
                "\ndoc/x\\.md\n  Ecstasy: The Language and the XVM  line 1\n  Introduction  line \\d+\n    On Priorities  line \\d+\n",
            )
        assertThat(tools.text(XTC_DOCS, """{"topic": "grammar"}""")).containsPattern("\n  misc  line \\d+: QualifiedName, Modifiers, ")

        // a rule's name gives the rule first, with the comment above it, and then the rules that use it
        val rule = tools.text(XTC_DOCS, """{"topic": "grammar", "query": "ArgumentExpression"}""").lines()
        assertThat(rule[0]).matches("\\d+ sections of `grammar` mention `ArgumentExpression`, best first\\.")
        assertThat(rule[2]).matches("grammar  doc/bnf\\.x:\\d+  misc > ArgumentExpression")
        assertThat(rule[4]).startsWith("# note: the \"_\" argument")
        assertThat(rule[5]).isEqualTo("ArgumentExpression")
        // a heading gives its section, before those that only mention its words; a heading in a code block is not one
        val narrowing = tools.text(XTC_DOCS, """{"query": "null-checking with type narrowing"}""").lines()
        assertThat(
            narrowing[2],
        ).matches("notes  doc/llm/ecstasy-skill\\.md:\\d+  Ecstasy / XDK working notes > Null-checking with type narrowing")
        assertThat(tools.text(XTC_DOCS, """{"topic": "cli", "query": "Create a library project"}"""))
            .doesNotContain("> Create a library project")
        assertThat(tools.text(XTC_DOCS, """{"query": "xyzzy plugh"}"""))
            .isEqualTo("No section of the docs mentions `xyzzy plugh`. $XTC_DOCS with no arguments lists the topics.")

        assertThat(tools.text(XTC_DOCS, """{"code": "lexer-03"}""")).startsWith("LEXER-03: Invalid character: \"{0}\".\n")
        assertThat(
            tools.error(XTC_DOCS, """{"code": "LEXER-1"}"""),
        ).startsWith("No diagnostic code is `LEXER-1`; those that start so: LEXER-10, ")
        assertThat(tools.error(XTC_DOCS, """{"code": "NOPE-1"}""")).endsWith(
            "; a code is a family and a number, such as COMPILER-01, of COMPILER, EMB, LAUNCHER, LEXER, PARSER, VERIFY.",
        )
        assertThat(tools.error(XTC_DOCS, """{"code": "LEXER-03", "query": "x"}"""))
            .isEqualTo("Give `code` alone; `topic` and `query` are for the documents.")
        assertThat(tools.error(XTC_DOCS, """{"topic": "java"}""")).startsWith("`topic` is one of `notes`, `language`, ")
    }

    @Test
    @Slow
    fun `xtc_test runs a module's tests, or those that its selectors select, and says each failure with its message and place`() {
        CompilerTestSupport.configure()
        write("Mathy.x", MATHY)
        write("App.x", "module App {\n    void run() {}\n}\n")
        McpWorkspace(listOf(directory.toFile().canonicalFile)) { XdkAdapter() }.use { workspace ->
            val tools = tools(workspace)
            workspace.firstDiagnostics.awaited("the workspace's first diagnostics")
            // every module's that has tests; a failure has its message, its place and its stack down to xunit's frames
            assertThat(tools.text(XTC_TEST))
                .startsWith("Tests of `Mathy`: 2 passed, 1 failed, in ")
                .contains("\n✗ fails  Mathy.x:8\n    one and one are not three\n", "\n    at fails() (Mathy.x:10)\n\nThe run's output, ")
                .doesNotContain("executor.", "inside works")
            assertThat(tools.text(XTC_TEST, """{"module": "Mathy", "tests": ["adds", "Inner"], "output": true}"""))
                .startsWith("Tests of `Mathy`: 2 passed, in ")
                .contains("\nOutput:\n", "inside works")
            // a test that never ends is stopped once `wait` runs out, whether it started by then or not
            write("Loops.x", LOOPS)
            assertThat(tools.text(XTC_TEST, """{"module": "Loops", "wait": 1}""")).contains("`wait`, 1 s, ran out")
        }
    }

    @Test
    @Slow
    fun `xtc_run runs a module with input, keeps one that still runs under its run ID, and stops it`() {
        CompilerTestSupport.configure()
        write(
            "Hello.x",
            "module Hello {\n    void run() {\n        @Inject Console console;\n        console.print(\"hello\");\n    }\n}\n",
        )
        write("Greet.x", GREET)
        write("Echo.x", ECHO)
        write("Spin.x", SPIN)
        write("Broken.x", "module Broken {\n    void run() {\n        Int x = \"nope\";\n    }\n}\n")
        McpWorkspace(listOf(directory.toFile().canonicalFile)) { XdkAdapter() }.use { workspace ->
            val tools = tools(workspace)
            workspace.firstDiagnostics.awaited("the workspace's first diagnostics")
            assertThat(tools.text(XTC_RUN, """{"module": "Hello"}""")).isEqualTo("`Hello` ended with the exit code 0.\n\nOutput:\nhello\n")
            assertThat(tools.text(XTC_RUN, """{"module": "Greet", "input": "Ada\n"}""")).endsWith("\nOutput:\nhi Ada\n")
            assertThat(tools.text(XTC_RUN, """{"module": "Broken"}"""))
                .startsWith("`Broken` did not run: its build failed.\nThe build failed: 1 of 1 module did not compile.\n")
                .contains("Broken.x:3:17 error ")

            // a program that waits for input runs on under its run ID, which input and its end then reach
            val echo = runId(tools.text(XTC_RUN, """{"module": "Echo", "wait": 0}"""))
            assertThat(tools.text(XTC_RUN, """{"runId": "$echo", "action": "input", "input": "a\n", "end": true}"""))
                .startsWith("`Echo` ended with the exit code 0.\n")
                .contains("echo a\n")
            assertThat(tools.error(XTC_RUN, """{"runId": "$echo"}""")).startsWith("No run has the ID `$echo`: ")

            // a program that never ends runs on until a call stops it
            val spin = runId(tools.text(XTC_RUN, """{"module": "Spin", "wait": 0}"""))
            assertThat(tools.text(XTC_RUN, """{"runId": "$spin", "wait": 0}""")).startsWith("`Spin` still runs, as the run `$spin`.\n")
            assertThat(tools.error(XTC_RUN, """{"runId": "$spin", "input": "x"}""")).isEqualTo("`input` and `end` go with `action` input.")
            assertThat(
                tools.text(XTC_RUN, """{"runId": "$spin", "action": "stop"}"""),
            ).startsWith("`Spin` was stopped, and ended with the exit code 143.\n")
        }
    }

    // what a default run checks of xtc_test and xtc_run: the answers that come before a build or a process starts
    @Test
    fun `xtc_test and xtc_run refuse the arguments that they cannot take, before anything builds or starts`() {
        CompilerTestSupport.configure()
        write("Mathy.x", MATHY)
        write("App.x", "module App {\n    void run() {}\n}\n")
        McpWorkspace(listOf(directory.toFile().canonicalFile)) { XdkAdapter() }.use { workspace ->
            val tools = tools(workspace)
            workspace.firstDiagnostics.awaited("the workspace's first diagnostics")
            assertThat(tools.error(XTC_TEST, """{"tests": ["adds"]}""")).isEqualTo("`tests` selects tests of one module: give `module`.")
            assertThat(tools.error(XTC_TEST, """{"module": "Mathy", "tests": ["nope"]}"""))
                .isEqualTo("No test of `Mathy` has the selector `nope`; its selectors: adds, fails, Inner, Inner.works.")
            assertThat(tools.error(XTC_TEST, """{"module": "App"}"""))
                .isEqualTo("The module `App` has no tests: xunit runs a module's methods annotated @Test.")
            assertThat(tools.error(XTC_TEST, """{"module": "Nope"}""")).startsWith("No module of the workspace is named `Nope`")

            assertThat(tools.error(XTC_RUN, "{}")).isEqualTo("`module` is missing")
            assertThat(tools.error(XTC_RUN, """{"action": "stop"}""")).isEqualTo("`action` acts on a run that started: give its `runId`.")
            assertThat(
                tools.error(XTC_RUN, """{"runId": "x", "module": "App"}"""),
            ).isEqualTo("`module` goes with a new run, not with `runId`.")
            assertThat(tools.error(XTC_RUN, """{"runId": "x"}""")).startsWith("No run has the ID `x`: ")
            assertThat(tools.error(XTC_RUN, """{"module": "Nope"}""")).startsWith("No module of the workspace is named `Nope`")
        }
    }

    @Test
    fun `a tool's unexpected failure is an error result that says what failed`() {
        val tool =
            workspaceTool("x_fails", "Fails", "Fails.", """{"type": "object", "additionalProperties": false}""") {
                throw ExecutionException(IllegalStateException("the index is gone"))
            }
        assertThat(mapOf(tool.name to tool).error("x_fails")).isEqualTo(
            "x_fails failed: the index is gone. The server's log has its stack; $XTC_STATUS says whether the language server still runs.",
        )
    }

    @Test
    fun `xtc_status says that the server still starts without waiting for it, and the tools say that it could not start`() {
        val held = HeldAdapter()
        McpWorkspace(listOf(directory.toFile()), held::make).use { workspace ->
            held.asked.awaited("the language server to start making its adapter")
            assertThat(tools(workspace).text(XTC_STATUS)).contains("State: starting, for ")
            held.release.countDown()
        }
        val failing: () -> Adapter = { throw IllegalStateException("no adapter in this test") }
        McpWorkspace(listOf(directory.toFile()), failing).use { workspace ->
            val tools = tools(workspace)
            // the start fails on its own thread; until then the server still starts
            workspace.server.handle { _, _ -> }.awaited("the language server's start to fail")
            assertThat(tools.text(XTC_STATUS)).contains("State: could not start: no adapter in this test.")
            assertThat(tools.error(XTC_DIAGNOSTICS))
                .isEqualTo("The language server could not start: no adapter in this test. $XTC_STATUS says more.")
        }
    }

    private fun write(
        path: String,
        text: String,
    ) {
        directory.resolve(path).also { Files.createDirectories(it.parent) }.let { Files.writeString(it, text) }
    }

    private companion object {
        /** A module with a test that passes, one that fails, and one in a class that prints. */
        val MATHY =
            """
            module Mathy {
                @Test
                void adds() {
                    assert 1 + 1 == 2;
                }

                @Test
                void fails() {
                    Int n = 1;
                    assert n + n == 3 as "one and one are not three";
                }

                class Inner {
                    @Test
                    void works() {
                        @Inject Console console;
                        console.print("inside works");
                    }
                }
            }
            """.trimIndent() + "\n"

        /** A program that greets the name it reads. */
        val GREET =
            """
            module Greet {
                void run() {
                    @Inject Console console;
                    String name = console.readLine();
                    console.print($"hi {name}");
                }
            }
            """.trimIndent() + "\n"

        /** A program that echoes each line it reads, until an empty one. */
        val ECHO =
            """
            module Echo {
                void run() {
                    @Inject Console console;
                    while (True) {
                        String line = console.readLine();
                        if (line == "") {
                            return;
                        }
                        console.print($"echo {line}");
                    }
                }
            }
            """.trimIndent() + "\n"

        /** A program that never ends. */
        val SPIN =
            """
            module Spin {
                void run() {
                    Int n = 0;
                    while (True) {
                        n++;
                    }
                }
            }
            """.trimIndent() + "\n"

        /** The run ID that an answer of xtc_run says, of a program that still runs. */
        fun runId(answer: String): String =
            Regex("still runs, as the run `([^`]+)`").find(answer)?.groupValues?.get(1)
                ?: throw AssertionError("no run ID in: $answer")

        /** A module with a test that never ends. */
        val LOOPS =
            """
            module Loops {
                @Test
                void forever() {
                    Int n = 0;
                    while (True) {
                        n++;
                    }
                }
            }
            """.trimIndent() + "\n"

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
