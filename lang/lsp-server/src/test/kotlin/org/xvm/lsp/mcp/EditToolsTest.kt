package org.xvm.lsp.mcp

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.adapter.CompilerTestSupport
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.adapter.xdk.XdkLexical
import org.xvm.testing.awaited
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture

/**
 * The edit tools, as a model calls them: `xtc_rename`, `xtc_fix` and `xtc_format` write the files that they change and
 * answer with a diff of what they wrote, and the tools called next see the files as they wrote them; a call that they
 * refuse, as a rename that the compiler can't prove or an action that is not there, writes nothing and says why.
 */
class EditToolsTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `xtc_rename renames a declaration and its uses, moves the file named after it, and the next calls see the new names`() {
        write("lib/Good.x", GOOD)
        write("Shapes.x", "module Shapes {\n    // a Circle is round\n    void run() {\n        Circle c = new Circle();\n    }\n}\n")
        write("Shapes/Circle.x", "class Circle {}\n")
        withTools { tools ->
            assertThat(tools.text(XTC_RENAME, """{"symbol": "Good:answer", "newName": "reply"}""")).isEqualTo(
                "Renamed `Good:answer` (lib/Good.x:2) to `reply`: changed 1 file.\n" +
                    // Shapes does not import Good, and modules outside the workspace may
                    "The compiler proved it over 1 module: Good.\n" +
                    "Ecstasy: modules outside the workspace that use 'answer' are not changed by this rename. To include " +
                    "them, add their folders to the MCP server's command line.\n" +
                    "\nlib/Good.x\n" +
                    "@@ -2 +2 @@\n-    Int answer() = 42;\n+    Int reply() = 42;\n" +
                    "@@ -4 +4 @@\n-    Int twice() = answer() * 2;\n+    Int twice() = reply() * 2;\n",
            )
            assertThat(read("lib/Good.x")).isEqualTo(GOOD.replace("answer", "reply"))
            // the server read the file again: the new name has the use, and the old one names nothing
            assertThat(tools.text(XTC_REFERENCES, """{"symbol": "Good:reply", "detail": "concise"}"""))
                .isEqualTo("1 reference to `Good:reply` (lib/Good.x:2) in 1 file.\n  lib/Good.x  4:19\n")
            assertThat(tools.error(XTC_RENAME, """{"symbol": "Good:answer", "newName": "reply"}"""))
                .startsWith("No declaration is named `Good:answer`")

            // a name that another method has would make a use mean that one: the compiler refuses it, and nothing changes
            assertThat(tools.error(XTC_RENAME, """{"symbol": "Good:twice", "newName": "reply"}""")).isEqualTo(
                "The language server refuses to rename `Good:twice` (lib/Good.x:4) to `reply`, as it can't prove that every name keeps " +
                    "its meaning: the new name, or its file, may be taken, a library may declare the member too, or the file is in " +
                    "none of the modules that xtc_status lists.",
            )
            assertThat(read("lib/Good.x")).isEqualTo(GOOD.replace("answer", "reply"))

            assertThat(tools.text(XTC_RENAME, """{"symbol": "Shapes:Circle", "newName": "Disk", "detail": "concise"}""")).isEqualTo(
                "Renamed `Shapes:Circle` (Shapes/Circle.x:1) to `Disk`: changed 2 files and moved 1 file.\n" +
                    "The compiler proved it over 1 module: Shapes.\n" +
                    "Ecstasy: modules outside the workspace that use 'Circle' are not changed by this rename. To include " +
                    "them, add their folders to the MCP server's command line.\n" +
                    "Ecstasy: 1 comment in the modules this rename changes spells 'Circle' and is not changed by it: Shapes.x:2.\n" +
                    "  Shapes.x  lines 4\n  Shapes/Disk.x  lines 1\n" +
                    "\nMoved:\n  Shapes/Circle.x to Shapes/Disk.x\n",
            )
            assertThat(directory.resolve("Shapes/Circle.x")).doesNotExist()
            assertThat(read("Shapes/Disk.x")).isEqualTo("class Disk {}\n")
            assertThat(read("Shapes.x")).contains("Disk c = new Disk();")
            assertThat(
                tools.text(XTC_SEARCH, """{"query": "Disk", "scope": "workspace"}"""),
            ).contains("Shapes:Disk  class  Shapes/Disk.x:1")

            assertThat(tools.error(XTC_RENAME, """{"symbol": "Good:reply", "newName": "return"}"""))
                .isEqualTo("`return` can't be a declaration's name.")
            assertThat(tools.error(XTC_RENAME, """{"symbol": "Map.getOrDefault", "newName": "getOr"}"""))
                .endsWith(" is not in the workspace folders; xtc_rename renames only the workspace's declarations.")
        }
    }

    @Test
    fun `xtc_fix lists the actions at a place and applies the one titled, and refuses one that is not there`() {
        write("Imports.x", "module Imports {\n    import ecstasy.text.StringBuffer;\n\n    Int answer() = 42;\n}\n")
        withTools { tools ->
            val listed = tools.text(XTC_FIX, """{"path": "Imports.x", "line": 2}""")
            assertThat(listed)
                .contains(" at Imports.x:2:\n", "  Remove unused import 'StringBuffer'  ")
                .endsWith("Give one's title as `title`, and $XTC_FIX applies it.")
            assertThat(read("Imports.x")).contains("import ecstasy.text.StringBuffer;")

            assertThat(tools.text(XTC_FIX, """{"path": "Imports.x", "line": 2, "title": "Remove unused import 'StringBuffer'"}"""))
                .startsWith("Applied `Remove unused import 'StringBuffer'` at Imports.x:2: changed 1 file.\n")
                .contains("\nImports.x\n", "-    import ecstasy.text.StringBuffer;\n")
            assertThat(read("Imports.x")).doesNotContain("import").contains("Int answer() = 42;")

            write("Totals.x", "module Totals {\n    Int sum(Int[] items) = 0;\n    Int max(Int[] items) = 0;\n}\n")
            assertThat(tools.error(XTC_FIX, """{"path": "Totals.x", "line": 2, "endLine": 3, "title": "Generate documentation comment"}"""))
                .isEqualTo(
                    "2 actions at Totals.x:2 to 3 are titled `Generate documentation comment`. " +
                        "Give one line, without `endLine`, or a `column` in it.",
                )
            assertThat(tools.text(XTC_FIX, """{"path": "Totals.x", "line": 2, "title": "Generate documentation comment"}"""))
                .contains("+     * @param items", "+     * @return")
            assertThat(read("Totals.x")).contains("     */\n    Int sum(Int[] items) = 0;\n    Int max(")

            assertThat(tools.error(XTC_FIX, """{"path": "Imports.x", "line": 2, "title": "Remove unused import 'StringBuffer'"}"""))
                .startsWith("No action at Imports.x:2 is titled `Remove unused import 'StringBuffer'`.\n")
            assertThat(tools.error(XTC_FIX, """{"path": "Imports.x", "line": 40}""")).startsWith("`line` is an integer from 1 to ")
            assertThat(tools.error(XTC_FIX, """{"path": ".", "line": 1}""")).isEqualTo("`.` is a folder; give a file.")
            assertThat(tools.error(XTC_FIX, """{"path": "Imports.x", "line": 1, "column": 9, "endColumn": 2}"""))
                .isEqualTo("`endColumn` is before `column`.")
        }
    }

    @Test
    fun `a file keeps its byte order mark, its line breaks and its characters`() {
        write("Marked.x", "\uFEFFmodule Marked {\r\n    /* é😀 */ Int before() = 1;\r\n    Int twice() = before() * 2;\r\n}\r\n")
        withTools { tools ->
            assertThat(tools.text(XTC_RENAME, """{"symbol": "Marked:before", "newName": "after"}""")).startsWith("Renamed `Marked:before`")
            assertThat(read("Marked.x"))
                .isEqualTo("\uFEFFmodule Marked {\r\n    /* é😀 */ Int after() = 1;\r\n    Int twice() = after() * 2;\r\n}\r\n")
        }
    }

    @Test
    fun `a file that changed since it was read stops the whole edit, and a failure part way says what was written`() {
        write("Good.x", GOOD)
        write("Other.x", "module Other {}\n")
        CompilerTestSupport.configure()
        OwnWorkspace(listOf(directory.toFile().canonicalFile)) { XdkAdapter() }.use { workspace ->
            val roots = Roots(workspace::folders)
            val file = roots.resolve("Good.x")
            val other = FileEdits.TextChange(roots.resolve("Other.x"), "module Other {}\n", "module Other { }\n")

            fun refused(
                before: String,
                known: FileSnapshot,
            ) {
                assertThatThrownBy {
                    val edit = FileEdits(listOf(other, FileEdits.TextChange(file, before, "module Good {}\n")), emptyList())
                    workspace.write(edit, roots, known)
                }.isInstanceOf(ToolError::class.java)
                    .hasMessage("`Good.x` changed on disk while the edit was made, so its lines may have moved. Nothing was written.")
                assertThat(read("Other.x")).isEqualTo(other.before)
            }
            workspace.current().awaited("the server to know the file")
            val first = workspace.known()
            val newer = GOOD.replace("42", "4200")
            write("Good.x", newer)
            // the server has not been told of it
            refused(before = newer, first)
            // another tool's look has told it since, but the edit was asked for before
            workspace.current().awaited("the server to know the file as it is")
            refused(before = newer, first)
            // the tool read the file before the server knew it
            refused(before = GOOD, workspace.known())
            assertThat(read("Good.x")).isEqualTo(newer)

            // a move never replaces what is where it leads, and then no text is written either
            fun move(to: String) = FileEdits.Move(file, file.resolveSibling(to), folder = false)
            assertThatThrownBy { workspace.write(FileEdits(listOf(other), listOf(move("Other.x"))), roots, workspace.known()) }
                .hasMessage("`Good.x` is to be moved to `Other.x`, which is there already. Nothing was written.")
            assertThat(read("Other.x")).isEqualTo(other.before)
            // the second of two moves of one file fails, after what was written before it
            assertThatThrownBy {
                workspace.write(FileEdits(listOf(other), listOf(move("New.x"), move("Newer.x"))), roots, workspace.known())
            }.isInstanceOf(ToolError::class.java)
                .hasMessageStartingWith("Could not move `Good.x` to `Newer.x`: ")
                .hasMessageContaining("NoSuchFileException")
                .hasMessageEndingWith(" Done before it:\n  write `Other.x`\n  move `Good.x` to `New.x`\nNothing after it was written.")
            assertThat(read("Other.x")).isEqualTo(other.after)
            assertThat(read("New.x")).isEqualTo(newer)

            // a call cancelled before it writes writes nothing
            val back = FileEdits(listOf(FileEdits.TextChange(roots.resolve("Other.x"), other.after, other.before)), emptyList())
            val cancelled = CompletableFuture<Throwable?>()
            Thread.ofVirtual().start {
                Thread.currentThread().interrupt()
                cancelled.complete(runCatching { workspace.write(back, roots, workspace.known()) }.exceptionOrNull())
            }
            assertThat(cancelled.awaited("the cancelled call to end")).isInstanceOf(InterruptedException::class.java)
            assertThat(read("Other.x")).isEqualTo(other.after)
        }
    }

    @Test
    fun `xtc_format writes the files that formatting changes, and leaves those it refuses or that are formatted already`() {
        write("Messy.x", "module Messy {\nvoid run() {\n}\n}\n")
        write("Tidy.x", "module Tidy {\n    void run() {\n    }\n}\n")
        write("Broken.x", "module Broken {\nString text = \"unfinished\n}\n")
        write("notes.txt", "text\n")
        withTools { tools ->
            assertThat(tools.text(XTC_FORMAT, """{"paths": ["."]}""")).isEqualTo(
                "Formatted 2 files: changed 1 file, 1 already formatted.\n" +
                    "Not formatted: Broken.x: ${XdkLexical.Formatted.Refusal.UNLEXED.reason}\n" +
                    "\nMessy.x\n@@ -2,2 +2,2 @@\n-void run() {\n-}\n+    void run() {\n+    }\n",
            )
            assertThat(read("Messy.x")).isEqualTo("module Messy {\n    void run() {\n    }\n}\n")
            assertThat(read("Broken.x")).startsWith("module Broken {\nString text")
            assertThat(tools.text(XTC_FORMAT, """{"paths": ["Messy.x", "Tidy.x"]}""")).isEqualTo("2 files formatted already.\n")
            assertThat(tools.error(XTC_FORMAT, """{"paths": ["notes.txt"]}""")).isEqualTo("`notes.txt` is no Ecstasy (.x) file.")
            assertThat(
                tools
                    .getValue(XTC_FORMAT)
                    .json()["annotations"]
                    .asJsonObject["idempotentHint"]
                    .asBoolean,
            ).isTrue()
        }
    }

    /** Calls [test] with the tools of a workspace over [directory], once its first diagnostics are pulled. */
    private fun withTools(test: (Map<String, McpTool>) -> Unit) {
        CompilerTestSupport.configure()
        OwnWorkspace(listOf(directory.toFile().canonicalFile)) { XdkAdapter() }.use { workspace ->
            workspace.firstDiagnostics.awaited("the workspace's first diagnostics")
            test(tools(workspace))
        }
    }

    private fun write(
        path: String,
        text: String,
    ) {
        directory.resolve(path).also { Files.createDirectories(it.parent) }.let { Files.writeString(it, text) }
    }

    private fun read(path: String): String = Files.readString(directory.resolve(path))

    private companion object {
        const val GOOD = "module Good {\n    Int answer() = 42;\n\n    Int twice() = answer() * 2;\n}\n"
    }
}
