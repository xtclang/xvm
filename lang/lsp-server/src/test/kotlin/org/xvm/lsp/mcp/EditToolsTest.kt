package org.xvm.lsp.mcp

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.adapter.CompilerTestSupport
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.testing.awaited
import java.nio.file.Files
import java.nio.file.Path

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
        write("Shapes.x", "module Shapes {\n    void run() {\n        Circle c = new Circle();\n    }\n}\n")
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
                "The language server refuses to rename `Good:twice` (lib/Good.x:4) to `reply`: it would change what another name means, " +
                    "or the file is in none of the modules that xtc_status lists.",
            )
            assertThat(read("lib/Good.x")).isEqualTo(GOOD.replace("answer", "reply"))

            assertThat(tools.text(XTC_RENAME, """{"symbol": "Shapes:Circle", "newName": "Disk", "detail": "concise"}""")).isEqualTo(
                "Renamed `Shapes:Circle` (Shapes/Circle.x:1) to `Disk`: changed 2 files and moved 1 file.\n" +
                    "The compiler proved it over 1 module: Shapes.\n" +
                    "Ecstasy: modules outside the workspace that use 'Circle' are not changed by this rename. To include " +
                    "them, add their folders to the MCP server's command line.\n" +
                    "  Shapes.x  lines 3\n  Shapes/Disk.x  lines 1\n" +
                    "\nMoved:\n  Shapes/Circle.x to Shapes/Disk.x\n",
            )
            assertThat(directory.resolve("Shapes/Circle.x")).doesNotExist()
            assertThat(read("Shapes/Disk.x")).isEqualTo("class Disk {}\n")
            assertThat(read("Shapes.x")).contains("Disk c = new Disk();")
            assertThat(
                tools.text(XTC_SEARCH, """{"query": "Disk", "scope": "workspace"}"""),
            ).contains("Shapes:Disk  class  Shapes/Disk.x:1")

            assertThat(tools.error(XTC_RENAME, """{"symbol": "Good:reply"}""")).isEqualTo("`newName` is missing")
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

            assertThat(tools.error(XTC_FIX, """{"path": "Imports.x", "line": 2, "title": "Remove unused import 'StringBuffer'"}"""))
                .startsWith("No action at Imports.x:2 is titled `Remove unused import 'StringBuffer'`.\n")
            assertThat(tools.error(XTC_FIX, """{"path": "Imports.x", "line": 40}""")).startsWith("`line` is an integer from 1 to ")
            assertThat(tools.error(XTC_FIX, """{"path": "Imports.x"}""")).isEqualTo("`line` is missing")
            assertThat(tools.error(XTC_FIX, """{"path": ".", "line": 1}""")).isEqualTo("`.` is a folder; give a file.")
            assertThat(tools.error(XTC_FIX, """{"path": "Imports.x", "line": 1, "column": 9, "endColumn": 2}"""))
                .isEqualTo("`endColumn` is before `column`.")
        }
    }

    @Test
    fun `a file with a byte order mark is edited as the compiler reads it, and keeps its mark`() {
        write("Marked.x", "\uFEFFmodule Marked { Int before() = 1; }\n")
        withTools { tools ->
            assertThat(tools.text(XTC_RENAME, """{"symbol": "Marked:before", "newName": "after"}""")).startsWith("Renamed `Marked:before`")
            assertThat(read("Marked.x")).isEqualTo("\uFEFFmodule Marked { Int after() = 1; }\n")
        }
    }

    @Test
    fun `xtc_format writes the files that formatting changes, and leaves those it refuses or that are formatted already`() {
        write("Messy.x", "module Messy {\nvoid run() {\n}\n}\n")
        write("Tidy.x", "module Tidy {\n    void run() {\n    }\n}\n")
        write("notes.txt", "text\n")
        withTools { tools ->
            assertThat(tools.text(XTC_FORMAT, """{"paths": ["."]}""")).isEqualTo(
                "Formatted 2 files: changed 1 file; 1 were formatted already.\n" +
                    "\nMessy.x\n@@ -2,2 +2,2 @@\n-void run() {\n-}\n+    void run() {\n+    }\n",
            )
            assertThat(read("Messy.x")).isEqualTo("module Messy {\n    void run() {\n    }\n}\n")
            assertThat(tools.text(XTC_FORMAT, """{"paths": ["Messy.x", "Tidy.x"]}""")).isEqualTo("2 files formatted already.\n")
            assertThat(tools.error(XTC_FORMAT, """{"paths": ["notes.txt"]}""")).isEqualTo("`notes.txt` is no Ecstasy (.x) file.")
            assertThat(tools.error(XTC_FORMAT)).isEqualTo("`paths` is missing: give the files or folders to format.")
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
