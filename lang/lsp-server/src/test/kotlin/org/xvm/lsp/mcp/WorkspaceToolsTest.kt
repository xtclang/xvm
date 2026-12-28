package org.xvm.lsp.mcp

import com.google.gson.JsonParser
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.Slow
import org.xvm.lsp.adapter.Adapter
import org.xvm.lsp.adapter.CompilerTestSupport
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.adapter.xdk.XdkLibrarySources
import org.xvm.testing.awaitUntil
import org.xvm.testing.awaited
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutionException
import java.util.concurrent.atomic.AtomicInteger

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
        OwnWorkspace(listOf(directory.toFile().canonicalFile)) { XdkAdapter() }.use { workspace ->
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
                XTC_RENAME,
                XTC_FIX,
                XTC_FORMAT,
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
            assertThat(readOnly.filterValues { !it }.keys).containsExactly(XTC_RENAME, XTC_FIX, XTC_FORMAT, XTC_BUILD, XTC_TEST, XTC_RUN)
            // each tool's arguments: with its default, or an exclamation mark where a call must give it
            val arguments =
                tools.mapValues { (_, tool) ->
                    val schema = tool.json()["inputSchema"].asJsonObject
                    val required = schema["required"]?.asJsonArray?.map { it.asString }.orEmpty()
                    schema["properties"].asJsonObject.entrySet().joinToString { (name, argument) ->
                        name + (argument.asJsonObject["default"]?.let { "=$it" } ?: if (name in required) "!" else "")
                    }
                }
            assertThat(arguments).containsAllEntriesOf(
                mapOf(
                    XTC_STATUS to "",
                    XTC_DIAGNOSTICS to "paths=[], severity=\"warning\", limit=100, detail=\"full\"",
                    XTC_SEARCH to "query!, kind, scope=\"all\", limit=50",
                    XTC_DESCRIBE to "symbol!, at, detail=\"full\"",
                    XTC_REFERENCES to "symbol!, at, limit=100, detail=\"full\"",
                    XTC_OUTLINE to "path, module, depth=3",
                    XTC_RENAME to "symbol!, at, newName!, detail=\"full\"",
                    XTC_FIX to "path!, line!, column, endLine, endColumn, title, detail=\"full\"",
                    XTC_FORMAT to "paths!, detail=\"full\"",
                    XTC_BUILD to "module, folder, rebuild=false, write=false",
                    XTC_TEST to "module, tests=[], output=false, wait=600",
                    XTC_RUN to "module, method, args=[], runId, action=\"output\", input, end=false, wait=30",
                    XTC_DEBUG to
                        "module, tests, method, args=[], stopOnEntry=false, breakpoints, exceptions, debugId, action=\"continue\", fiber, wait=30",
                    XTC_EVALUATE to "debugId!, expressions=[], frame=1, fiber, run=false",
                ),
            )
            // Claude Code cuts a description at 4,096 characters
            assertThat(tools.filterValues { it.description.length >= 4096 }.keys).isEmpty()
            workspace.firstDiagnostics.awaited("the workspace's first diagnostics")

            val status = tools.text(XTC_STATUS)
            assertThat(status).contains(
                "State: ready.",
                "Modules (2):\n  Broken  Broken.x\n  Good  lib/Good.x\n",
                "\nNot on: the tools of explore (type and call hierarchies, implementations, a type's members, and the types that " +
                    "the compiler infers), project (snippet checks, new projects, and the compiled code of modules), " +
                    "debug (the debugger: breakpoints, stepping, and the variables of a program or a test that stops). The user can " +
                    "turn them on in the editor's settings, or with `--tools=explore,project,debug` in the server's command line.\n",
            )

            val all = tools.text(XTC_DIAGNOSTICS)
            assertThat(all.lines().first()).matches("2 errors.* in 1 file in the workspace, of 2 compiled\\..*")
            assertThat(all).contains("\nBroken.x\n  3:", "    Int n = \"text\";\n", "  4:", "    String s = 3;\n")
            // a compiler message starts with its code, which the line gives once
            assertThat(all).containsPattern("\\d+:\\d+ error [A-Z]+-\\d+: ").doesNotContainPattern("([A-Z]+-\\d+): \\1:")
            assertThat(tools.text(XTC_DIAGNOSTICS, """{"detail": "concise"}"""))
                .contains("\nBroken.x\n  3:", "  4:")
                .doesNotContain("Int n = \"text\";", "String s = 3;")
            assertThat(
                tools.text(XTC_DIAGNOSTICS, """{"paths": ["lib"]}"""),
            ).isEqualTo("No errors or warnings in the given paths, in 1 file compiled.")
            assertThat(tools.text(XTC_DIAGNOSTICS, """{"severity": "error", "limit": 1}"""))
                .contains("Listed: 1 of 2, the most severe. Narrow with `paths` or `severity`, or raise `limit`.")
                .contains("  3:")
                .doesNotContain("  4:")

            assertThat(tools.error(XTC_DIAGNOSTICS, """{"severity": "fatal"}"""))
                .isEqualTo("`severity` is one of `error`, `warning`, `information`, `hint`, not \"fatal\"")
            assertThat(tools.error(XTC_DIAGNOSTICS, """{"limit": 0}""")).isEqualTo("`limit` is an integer from 1 to 1000, not 0")
            assertThat(
                tools.error(XTC_DIAGNOSTICS, """{"paths": ["../elsewhere"]}"""),
            ).startsWith("`../elsewhere` is outside the workspace folders")
            assertThat(tools.error(XTC_DIAGNOSTICS, """{"paths": [""]}""")).isEqualTo("A blank path names no file or folder")
            assertThat(
                tools.error(XTC_DIAGNOSTICS, """{"paths": ["absent"]}"""),
            ).isEqualTo("`absent` is no file or folder in the workspace")
            assertThat(tools.error(XTC_STATUS, """{"verbose": true}""")).isEqualTo("Unknown arguments `verbose`: it takes none")

            assertThat(tools.text(XTC_SEARCH, """{"query": "answer", "scope": "workspace"}"""))
                .startsWith("1 symbol for `answer`.\nNot searched, ")
                .endsWith(": Broken. $XTC_DIAGNOSTICS says why.\n  Good:answer  method  lib/Good.x:3\n")
            assertThat(tools.text(XTC_SEARCH, """{"query": "Good", "kind": "module"}""")).contains("\n  Good  module  lib/Good.x:1\n")
            assertThat(tools.text(XTC_SEARCH, """{"query": "Map.getOrDefault", "scope": "libraries"}"""))
                .containsPattern("\n  ecstasy:maps\\.Map\\.getOrDefault  method  \\S*ecstasy/maps/Map\\.x:\\d+\n")
            assertThat(
                tools.text(XTC_SEARCH, """{"query": "getOrDefault", "scope": "workspace"}"""),
            ).containsPattern("^No symbols for `getOrDefault` with this `scope`: \\d+ symbols? left out\\.\nNot searched, .*: Broken\\.")
            assertThat(
                tools.text(XTC_SEARCH, """{"query": "nothingIsNamedSo", "kind": "method"}"""),
            ).startsWith("No symbols for `nothingIsNamedSo`.")
            // the libraries have more than Go to Symbol lists, an exact name perhaps among the rest
            val get = tools.text(XTC_SEARCH, """{"query": "get", "scope": "libraries", "limit": 1}""")
            val matches = Regex("Listed: 1 of (\\d+), closest first\\. .*, or raise `limit`\\.").find(get)!!.groupValues[1].toInt()
            assertThat(matches).isGreaterThan(XdkLibrarySources.SYMBOL_LIMIT)
            assertThat(tools.text(XTC_SEARCH, """{"query": "Service.AutoPassable", "kind": "type"}"""))
                .containsPattern("\n  ecstasy:Service\\.AutoPassable  class  \\S*ecstasy/Service\\.x:\\d+\n")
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
                .isEqualTo("No references to `Good:twice` (lib/Good.x:5).\n$NOT_BY_NAME")
            assertThat(tools.error(XTC_REFERENCES, """{"symbol": "answer", "at": "lib/Good.x:4"}"""))
                .isEqualTo("No declaration named `answer` is at `lib/Good.x:4`; those named so are at:\n  Good:answer  lib/Good.x:3")

            val tree = "\nlib/Good.x\n  Good  module  line 1\n    answer  method  line 3  Int ()\n    twice  method  line 5  Int ()\n"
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
                "No declaration that could be searched is named `Good:answe`; near matches: `Good:answer`. " +
                    "$XTC_SEARCH finds declarations by name, and lists each by the name that `symbol` takes.\n" +
                    "Not searched, as each does not compile or imports a module that does not: Broken. $XTC_DIAGNOSTICS says why.",
            )

            // a module builds alone, into memory, compiled again with rebuild, and else reused from the compile before,
            // and written to a file with write; the workspace fails with Broken's errors, one line each
            assertThat(tools.text(XTC_BUILD, """{"module": "Good", "rebuild": true}"""))
                .isEqualTo("The build succeeded: 1 module.\n  ✓ Good\n")
            assertThat(directory.resolve("build/xtc/embedded")).doesNotExist()
            assertThat(tools.text(XTC_BUILD, """{"module": "Good", "write": true}"""))
                .isEqualTo(
                    "The build succeeded: 1 module.\n  ✓ Good  build/xtc/embedded/lib/Good.xtc, reused: an earlier compile had the same sources\n",
                )
            assertThat(directory.resolve("build/xtc/embedded/lib/Good.xtc")).isRegularFile()
            assertThat(tools.text(XTC_BUILD))
                .startsWith("The build failed: 1 of 2 modules did not compile.\n  ✗ Broken\n  ✓ Good, reused: ")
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
    fun `what is not compiled is named, and is not taken for clean, absent or unused`() {
        write("Lib.x", "module Lib {\n    static Int one() = 1;\n    import ecstasy.text.RegEx;\n}\n")
        write("App.x", "module App {\n    package lib import Lib;\n    Int two() = lib.one();\n    Int bad = \"text\";\n}\n")
        listOf("Twin.x", "Twin2.x").forEach { write(it, "module Twin {\n    Int bad = \"text\";\n}\n") }
        write("Loose.x", "class Loose {\n    Int bad = \"text\";\n}\n")
        // a module whose member does not parse: its file is not checked, and what it imports is not all known
        write("Part.x", "module Part {\n    Int bad = \"text\";\n}\n")
        write("Part/Half.x", "class Half {\n    Int half( = 1;\n}\n")
        val unasked = "Not searched, as each does not compile or imports a module that does not: App, Part. $XTC_DIAGNOSTICS says why."
        val twins = "Not compiled, as they declare the same module: `Twin.x`, `Twin2.x`."
        val left = "$twins\nNot compiled, as no module of the workspace has it: `Loose.x`."
        tools { tools ->
            assertThat(
                tools.text(XTC_DIAGNOSTICS),
            ).contains(" in 2 files in the workspace, of 4 compiled.\n$left\n\nApp.x\n  4:", "\nPart/Half.x\n  2:")
            assertThat(tools.text(XTC_STATUS)).contains("  App  App.x\n  Lib  Lib.x\n  Part  Part.x\n$left\n")
            assertThat(tools.text(XTC_DIAGNOSTICS, """{"paths": ["Part.x"]}"""))
                .startsWith("No errors or warnings in the given paths, but not all is checked.\nNot checked whole: module `Part` has ")
                .containsPattern(" outside the given paths, the first at `Part/Half\\.x:2:\\d+`\\.$")
            assertThat(tools.text(XTC_OUTLINE, """{"path": "Loose.x"}"""))
                .endsWith("\nLoose.x\n  Not outlined, as it is not compiled; $XTC_DIAGNOSTICS says why.\n")
            assertThat(
                tools.text(XTC_DIAGNOSTICS, """{"paths": ["Lib.x"]}"""),
            ).isEqualTo("No errors or warnings in the given paths, in 1 file compiled.")
            assertThat(
                tools.text(XTC_DIAGNOSTICS, """{"paths": ["Twin2.x"]}"""),
            ).isEqualTo("Nothing was compiled in the given paths.\n$twins")
            assertThat(tools.text(XTC_DIAGNOSTICS, """{"paths": ["Lib.x", "Loose.x"]}""")).isEqualTo(
                "No errors or warnings in the given paths, in 1 file compiled.\nNot compiled, as no module of the workspace has it: `Loose.x`.",
            )
            write("docs/notes.txt", "none")
            assertThat(tools.text(XTC_DIAGNOSTICS, """{"paths": ["docs"]}""")).isEqualTo(
                "Nothing was compiled in the given paths.\nNot compiled: `docs`, as no module of the workspace has a source there.",
            )
            assertThat(tools.text(XTC_REFERENCES, """{"symbol": "Lib:one"}"""))
                .isEqualTo("No references to `Lib:one` (Lib.x:2) in the modules that compile.\n$NOT_BY_NAME\n$unasked\n$left")
            // an import is a use, and more may be in the modules that are not searched
            assertThat(tools.text(XTC_REFERENCES, """{"symbol": "ecstasy:text.RegEx"}"""))
                .startsWith("1 reference to `ecstasy:text.RegEx` (")
                .endsWith(" in 1 file.\n$unasked\n$left\n\nLib.x\n  3:25  import ecstasy.text.RegEx;\n")
            assertThat(tools.text(XTC_SEARCH, """{"query": "App:two"}""")).startsWith("No symbols for `App:two`.\n$unasked\n$left\n")
            assertThat(tools.error(XTC_DESCRIBE, """{"symbol": "App:two"}"""))
                .startsWith("No declaration that could be searched is named `App:two`")
                .endsWith("\n$unasked\n$left")

            // modules that import each other, with which none is compiled
            write("Lib.x", "module Lib {\n    package app import App;\n    static Int one() = 1;\n}\n")
            val cycle = "None of the workspace's modules is compiled until this is put right: Cyclic source dependencies: App -> Lib -> App"
            assertThat(tools.error(XTC_DIAGNOSTICS)).isEqualTo(cycle)
            assertThat(tools.error(XTC_SEARCH, """{"query": "one"}""")).isEqualTo(cycle)
            assertThat(tools.error(XTC_DESCRIBE, """{"symbol": "Lib:one"}""")).isEqualTo(cycle)
            assertThat(tools.error(XTC_REFERENCES, """{"symbol": "Lib:one"}""")).isEqualTo(cycle)
            assertThat(tools.error(XTC_OUTLINE, """{"path": "Lib.x"}""")).isEqualTo(cycle)
            assertThat(tools.text(XTC_STATUS)).contains("State: ready.\nProblem: none of the modules is compiled")
        }
    }

    @Test
    fun `the program of the test plan's section on coding agents is answered as its rows say`() {
        val shop = Files.readString(Path.of(System.getProperty("xtc.composite.root"), "lang/test-fixtures/coding-agents/Shop.x"))
        write("Shop.x", shop)
        tools { tools ->
            assertThat(tools.text(XTC_SEARCH, """{"query": "total"}"""))
                .containsPattern(
                    "^\\d+ symbols for `total`: 1 in the workspace, \\d+ in libraries\\.\n  Shop:total  method  Shop\\.x:13\n  ",
                )
            // which waits for no start, as the search before it does
            assertThat(tools.text(XTC_STATUS))
                .startsWith("Ecstasy language server ")
                .contains("Workspace folders: ${directory.toFile().canonicalFile}.\nState: ready.", "\nModules (1):\n  Shop  Shop.x\n")
            assertThat(tools.text(XTC_DESCRIBE, """{"symbol": "Shop:total"}"""))
                .startsWith("\nShop:total  method  Shop.x:13\n")
                .contains("total(Priced[] items)", "The sum of the prices of the items.", "\n  19      }\n")
            assertThat(
                tools.text(XTC_REFERENCES, """{"symbol": "total"}"""),
            ).startsWith("2 references to `Shop:total` (Shop.x:13) in 1 file.\n\nShop.x\n  22:")
                .contains("\n  28:")
            assertThat(tools.text(XTC_OUTLINE, """{"path": "Shop.x"}""").trimEnd()).isEqualTo(
                """
                Outline of `Shop.x`, to depth 3.

                Shop.x
                  Shop  module  line 2
                    Priced  interface  line 4
                      price  property  line 5  Int
                    Book  const  line 8
                      title  property  line 8  String
                      price  property  line 8  Int
                    Pen  const  line 10
                      price  property  line 10  Int
                    total  method  line 13  Int (Priced[] items)
                    average  method  line 21  Int (Priced[] items)
                    run  method  line 26  void ()
                    shouldAverage  method  line 32  void ()
                    shouldFail  method  line 37  void ()
                """.trimIndent(),
            )

            write("Shop.x", shop.replace("items.size", "items.siez"))
            assertThat(tools.text(XTC_DIAGNOSTICS))
                .startsWith("1 error in 1 file in the workspace, of 1 compiled.\n\nShop.x\n  23:22 error COMPILER-36: ")
                .endsWith("\n    return sum / items.siez;\n")
            assertThat(tools.error(XTC_REFERENCES, """{"symbol": "Shop:total"}"""))
                .contains(
                    "No declaration that could be searched is named `Shop:total`",
                    "\nNot searched, as each does not compile",
                    ": Shop. ",
                )
            write("Shop.x", shop)
            assertThat(tools.text(XTC_DIAGNOSTICS)).isEqualTo("No errors or warnings in the workspace, in 1 file compiled.")
        }
    }

    @Test
    fun `files with errors come before those with warnings, which severity error leaves out`() {
        // the warning's file comes first by its path
        write("A.x", "module A { class Base { @Atomic Int x = 1; } class Derived extends Base { @Atomic @Override Int x = 2; } }\n")
        write("B.x", "module B {\n    Int bad = \"text\";\n}\n")
        tools { tools ->
            val both = tools.text(XTC_DIAGNOSTICS)
            assertThat(
                both,
            ).startsWith(
                "1 error and 1 warning in 2 files in the workspace, of 2 compiled.\n\nB.x\n  2:",
            ).contains("\nA.x\n  1:", " warning VERIFY-75: ")
            assertThat(tools.text(XTC_DIAGNOSTICS, """{"severity": "error"}"""))
                .startsWith(
                    "1 error in 1 file in the workspace, of 2 compiled. Below error, not listed: 1 warning; `severity`: `warning` lists them.\n\nB.x\n",
                ).doesNotContain("A.x")
        }
    }

    @Test
    fun `a call whose declaration moves while it asks about its place starts again`() {
        write("Good.x", "module Good {\n    Int one() = 1;\n    Int two() = one();\n}\n")
        CompilerTestSupport.configure()
        val folder = directory.toFile().canonicalFile
        OwnWorkspace(listOf(folder)) { XdkAdapter() }.use { workspace ->
            val server = workspace.current().awaited("the language server")
            val roots = Roots { listOf(folder) }
            assertThat(server.withDeclarations("Good:one", roots) { it.items.single().qualifiedName }).isEqualTo("Good:one")
            assertThatThrownBy {
                server.withDeclarations("Good:one", roots) { write("Good.x", "module Good {\n    Int none = 0;\n    Int one() = 1;\n}\n") }
            }.isInstanceOf(Overtaken::class.java)
        }
    }

    @Test
    fun `a declaration's source is all of it and no more, and an outline says what each takes and gives`() {
        write("Shapes.x", SHAPES)
        tools { tools ->
            // the braces of a string or a comment end nothing, and an annotation belongs to what it annotates
            assertThat(tools.text(XTC_DESCRIBE, """{"symbol": "Shapes:find"}""")).endsWith(
                "\nSource:\n" +
                    "  6      conditional Int find(String text, Int from = 0) {\n" +
                    "  7          String open = \"{{\"; // }\n" +
                    "  8          return False;\n" +
                    "  9      }\n",
            )
            assertThat(tools.text(XTC_DESCRIBE, """{"symbol": "Shapes:toString"}"""))
                .endsWith("\nSource:\n  2      @Override\n  3      String toString() = \"}\";\n")
            assertThat(tools.text(XTC_DESCRIBE, """{"symbol": "Shapes:Shape"}"""))
                .contains("\n  11      class Shape {\n")
                .endsWith("\n  30          Int a14;\n  … the declaration goes on to line 32.\n")
            assertThat(tools.text(XTC_OUTLINE, """{"path": "Shapes.x"}""")).contains(
                "\n    toString  method  line 2  String ()\n    find  method  line 6  conditional Int (String text, Int from = …)\n",
                "\n    Shape  class  line 11\n      construct  method  line 12  (Int sides)\n      sides  property  line 16  Int\n",
            )
        }
    }

    @Test
    fun `an answer too long for one file is cut within it, and says how much it lists`() {
        val count = 400
        val properties = (1..count).joinToString("") { "    Int aPropertyWhoseNameIsLongEnoughToFillTheOutline$it = \"text\";\n" }
        write("Long.x", "module Long {\n$properties}\n")
        tools { tools ->
            val diagnostics = tools.text(XTC_DIAGNOSTICS, """{"limit": 1000, "detail": "concise"}""")
            val listed = Regex("Listed: (\\d+) of $count, ").find(diagnostics)!!.groupValues[1].toInt()
            assertThat(diagnostics.lines().count { " error " in it }).isEqualTo(listed).isBetween(1, count - 1)
            assertThat(tools.text(XTC_OUTLINE, """{"path": "Long.x"}"""))
                .contains(
                    "Cut in `Long.x`: narrow `path`, or lower `depth`.\n\nLong.x\n  Long  module  line 1\n    aPropertyWhoseNameIsLongEnoughToFillTheOutline1  property  line 2  Int\n",
                ).doesNotContain("aPropertyWhoseNameIsLongEnoughToFillTheOutline$count ")
        }
    }

    @Test
    fun `a library's declaration has its uses in the workspace, a place picks an overload, and two folders' files are told apart`() {
        val use = "    Int one(Map<String, Int> ages) = ages.getOrDefault(\"a\", 1);\n"
        write("a/Main.x", "module First {\n$use    Int same(Int n) = n;\n    Int same(String s) = s.size;\n    class Tag {}\n}\n")
        val append = "    void add(File file, Byte[] bytes) {\n        file.append(bytes);\n    }\n"
        write("b/Main.x", "module Second {\n$use$append    package first import First;\n    first.Tag? tag = Null;\n}\n")
        tools("a", "b") { tools ->
            val second = directory.toFile().canonicalFile.resolve("b/Main.x")
            assertThat(tools.text(XTC_REFERENCES, """{"symbol": "Map.getOrDefault", "detail": "concise"}"""))
                .startsWith("2 references to `ecstasy:maps.Map.getOrDefault` (")
                .endsWith(" in 2 files.\n  $second  2:43\n  Main.x  2:43\n")
            // of a library's overloads, the one that has no body
            val overload = tools.text(XTC_SEARCH, """{"query": "fs.File.append"}""").lines().first { "ecstasy:fs.File.append " in it }
            assertThat(tools.text(XTC_REFERENCES, """{"symbol": "fs.File.append", "at": "${overload.substringAfterLast("  ")}"}"""))
                .contains("1 reference to ", "\n  4:14  file.append(bytes);\n")
            assertThat(tools.text(XTC_REFERENCES, """{"symbol": "Second:first"}"""))
                .isEqualTo("1 reference to `Second:first` ($second:6) in 1 file.\n\n$second\n  7:5  first.Tag? tag = Null;\n")
            assertThat(tools.text(XTC_DESCRIBE, """{"symbol": "same", "at": "Main.x:4", "detail": "concise"}"""))
                .startsWith("\nFirst:same  method  Main.x:4\n")
                .doesNotContain("Main.x:3")
            assertThat(tools.error(XTC_REFERENCES, """{"symbol": "same"}""")).isEqualTo(
                "2 declarations are named `same`, as overloads are; give `at`, one of these places:\n  First:same  Main.x:3\n  First:same  Main.x:4",
            )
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
            "lang/doc/user-guide/, 9 pages, ",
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
        // the message names xunit, as a user's may, which hides no frame
        write("Mathy.x", MATHY.replace("one and one are not three", "not three, says xunit"))
        write("App.x", "module App {\n    void run() {}\n}\n")
        OwnWorkspace(listOf(directory.toFile().canonicalFile)) { XdkAdapter() }.use { workspace ->
            val tools = tools(workspace)
            workspace.firstDiagnostics.awaited("the workspace's first diagnostics")
            // every module's that has tests; a failure has its message, its place and its stack down to the test
            assertThat(tools.text(XTC_TEST))
                .startsWith("Tests of `Mathy`: 2 passed, 1 failed, in ")
                .contains("\n✗ fails  Mathy.x:8\n    not three, says xunit\n", "\n    at fails() (Mathy.x:10)\n\nThe run's output, ")
                .doesNotContain("executor.", "inside works")
            assertThat(tools.text(XTC_TEST, """{"module": "Mathy", "tests": ["adds", "Inner"], "output": true}"""))
                .startsWith("Tests of `Mathy`: 2 passed, in ")
                .contains("\nOutput:\n", "inside works")
            // a test that never ends is stopped once `wait` runs out, whether it started by then or not
            write("Loops.x", LOOPS)
            assertThat(tools.text(XTC_TEST, """{"module": "Loops", "wait": 1}""")).contains("`wait`, 1 s, ran out")

            // a cancel, as when the client is gone, ends the call and the program whose test still runs
            val server = workspace.server.awaited()
            val finished = CompletableFuture<Unit>()
            val outcome = CompletableFuture<Throwable?>()
            val arguments = JsonParser.parseString("""{"module": "Loops"}""").asJsonObject
            val call = ToolCall(arguments) { _, _, message -> if (message.startsWith("loops")) finished.complete(Unit) }
            val caller =
                Thread.ofVirtual().start {
                    outcome.complete(
                        runCatching { tools.getValue(XTC_TEST).call(call) }.exceptionOrNull(),
                    )
                }
            finished.awaited("the first test to finish")
            val workers = server.runWorkerPids()
            caller.interrupt()
            assertThat(outcome.awaited("the call to end")).isInstanceOf(InterruptedException::class.java)
            awaitUntil("the program's process ends") { !server.runWorkerPids().containsAll(workers) }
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
        OwnWorkspace(listOf(directory.toFile().canonicalFile)) { XdkAdapter() }.use { workspace ->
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
        OwnWorkspace(listOf(directory.toFile().canonicalFile)) { XdkAdapter() }.use { workspace ->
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
            workspaceTool("x_fails", "Fails", "Fails.", NoArguments) {
                throw ExecutionException(IllegalStateException("the index is gone"))
            }
        assertThat(mapOf(tool.name to tool).error("x_fails")).isEqualTo(
            "x_fails failed: the index is gone. The server's log has its stack; $XTC_STATUS says whether the language server still runs.",
        )
    }

    @Test
    fun `a cancelled call cancels the request of the language server that it waits for`() {
        val request = CompletableFuture<String>()
        val outcome = CompletableFuture<Throwable?>()
        Thread.ofVirtual().start { outcome.complete(runCatching { request.answer() }.exceptionOrNull()) }.interrupt()
        assertThat(outcome.awaited("the call to end")).isInstanceOf(InterruptedException::class.java)
        assertThat(request).isCancelled()
    }

    @Test
    fun `a call that a change overtakes is made again, and says so when changes keep overtaking it`() {
        fun tool(
            overtaken: Int,
            hints: ToolHints = ToolHints.READ_ONLY,
        ): Map<String, McpTool> {
            val calls = AtomicInteger()
            val tool =
                workspaceTool("x_reads", "Reads", "Reads.", NoArguments, hints) {
                    // as a request fails that is made of one that a change ended
                    val ended = CompletableFuture.failedFuture<String>(CompletionException(CancellationException()))
                    ToolResult.text(
                        (
                            if (calls.getAndIncrement() <
                                overtaken
                            ) {
                                ended
                            } else {
                                CompletableFuture.completedFuture("read")
                            }
                        ).answer(),
                    )
                }
            return mapOf(tool.name to tool)
        }
        assertThat(tool(overtaken = 2).text("x_reads")).isEqualTo("read")
        // a tool that writes is not called twice for one call
        assertThat(tool(overtaken = 1, ToolHints.EDITS).error("x_reads")).endsWith("Call the tool again.")
        assertThat(tool(overtaken = Int.MAX_VALUE).error("x_reads")).isEqualTo("The workspace changed. Call the tool again.")
    }

    @Test
    fun `xtc_status says that the server still starts without waiting for it, and the tools say that it could not start`() {
        val held = HeldAdapter()
        OwnWorkspace(listOf(directory.toFile()), held::make).use { workspace ->
            held.asked.awaited("the language server to start making its adapter")
            assertThat(tools(workspace).text(XTC_STATUS)).contains("State: starting, for ")
            held.release.countDown()
        }
        val failing: () -> Adapter = { throw IllegalStateException("no adapter in this test") }
        OwnWorkspace(listOf(directory.toFile()), failing).use { workspace ->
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

    /** Calls [use] with the tools over [folders] of the directory, by default the directory itself. */
    private fun tools(
        vararg folders: String = arrayOf("."),
        use: (Map<String, McpTool>) -> Unit,
    ) {
        CompilerTestSupport.configure()
        OwnWorkspace(folders.map { directory.resolve(it).toFile().canonicalFile }) { XdkAdapter() }.use { use(tools(it)) }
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

        /** Braces in a string and a comment, an annotation on a line of its own, and a class of more than 20 lines. */
        val SHAPES =
            """
            module Shapes {
                @Override
                String toString() = "}";

                /** Finds it. */
                conditional Int find(String text, Int from = 0) {
                    String open = "{{"; // }
                    return False;
                }

                class Shape {
                    construct(Int sides) {
                        this.sides = sides;
                    }

                    Int sides;
            """.trimIndent() + "\n" +
                (1..15).joinToString("") {
                    "        Int a$it;\n"
                } + "    }\n}\n"

        /** A module with a test that passes with its first argument, and never ends with its second. */
        val LOOPS =
            """
            module Loops {
                package xunit import xunit.xtclang.org;

                import xunit.annotations.ParameterizedTest;

                static Boolean[] outcomes() = [True, False];

                @ParameterizedTest(outcomes)
                void loops(Boolean ends) {
                    Int n = 0;
                    while (!ends) {
                        n++;
                    }
                }
            }
            """.trimIndent() + "\n"
    }
}
