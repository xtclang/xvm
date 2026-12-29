package org.xvm.lsp.mcp

import com.google.gson.JsonPrimitive
import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.FileChangeType
import org.eclipse.lsp4j.FileEvent
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** The project group's tools: snippet checks, disassembly from the server's memory, and new projects. */
class ProjectToolsTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `a snippet compiles apart, as a module or inside one, and its problems are placed in it as given`() {
        withTools(directory, setOf(ToolGroup.PROJECT)) { _, tools ->
            fun check(source: String) = tools.text(XTC_CHECK_SNIPPET, """{"source": ${quoted(source)}}""")
            assertThat(check("module Try {\n    Int x = 1;\n}\n")).isEqualTo("The snippet compiles, with no errors or warnings.\n")
            assertThat(check("// a module\n@web.WebApp module Try { package web import web.xtclang.org; }\n"))
                .isEqualTo("The snippet compiles, with no errors or warnings.\n")
            assertThat(check("module Try {\n    Int x = \"one\";\n}\n"))
                .isEqualTo(
                    "The snippet has 1 error:\n" +
                        "  2:13  error  COMPILER-43  Type mismatch: \"Int\" expected, \"String\" found.\n" +
                        "      Int x = \"one\";\n",
                )
            assertThat(check("class Point(Int x, Int y) {\n    Int sum() = x + y;\n}\n"))
                .isEqualTo("The snippet compiles, with no errors or warnings, inside a module of its own.\n")
            assertThat(check("Int twice(Int n) {\n    return n * 2\n}\n"))
                .isEqualTo(
                    "The snippet has 1 error, inside a module of its own:\n" +
                        "  2:17  error  PARSER-29  Semicolon is missing.\n" +
                        "      return n * 2\n",
                )
        }
    }

    @Test
    fun `a module's code comes from memory, its sources' as they are now or a library's, and nothing is written`() {
        Files.writeString(
            directory.resolve("Shapes.x"),
            "module Shapes {\n    const Point(Int x, Int y) {\n        Int sum() = x + y;\n    }\n}\n",
        )
        Files.writeString(
            directory.resolve("Uses.x"),
            "module Uses {\n    package shapes import Shapes;\n    Int total() = new shapes.Point(1, 2).sum();\n}\n",
        )
        withTools(directory, setOf(ToolGroup.PROJECT)) { workspace, tools ->
            assertThat(tools.text(XTC_DISASSEMBLE, """{"module": "Uses", "method": "total"}""").replace(Regex("#-\\d+"), "#const"))
                .isEqualTo(
                    "1 method of `Uses`, compiled from its sources as they are now:\n\n" +
                        "total()\n[0] LINE_2\n[1] VAR #const, #0\n[2] VAR #const, #1\n" +
                        "[3] NEW_N #const(<label>, #const) -> #1\n[4] NVOK_01 #1.#const() -> #0\n[5] RETURN_1 #0\n",
                )
            assertThat(tools.text(XTC_DISASSEMBLE, """{"module": "json.xtclang.org", "method": "arrayBuilder"}"""))
                .startsWith("1 method of `json.xtclang.org`, the XDK library that the language server bundles:\n\narrayBuilder()\n[0] ")
            // a module that imports others, each of whose methods prints, cut to fit with what is left out
            assertThat(tools.text(XTC_DISASSEMBLE, """{"module": "ecstasy.xtclang.org"}"""))
                .containsPattern("^\\d{4,} methods of `ecstasy.xtclang.org`, the XDK library that the language server bundles:\n")
                .containsPattern("\nShown: \\d+ of \\d{4,}\\. Ask for one with `method`; not shown: ")
            assertThat(tools.error(XTC_DISASSEMBLE, """{"module": "Uses", "method": "absent"}"""))
                .isEqualTo("`Uses` has no method named `absent`.")
            assertThat(tools.error(XTC_DISASSEMBLE, """{"module": "Nothing"}"""))
                .isEqualTo("No module of the workspace or its libraries is named `Nothing`; xtc_status lists the workspace's.")
            val broken = directory.resolve("Broken.x")
            Files.writeString(broken, "module Broken {\n    Int f() = \"no\";\n}\n")
            workspace.wrote(listOf(FileEvent(broken.toUri().toString(), FileChangeType.Created))).get()
            assertThat(tools.error(XTC_DISASSEMBLE, """{"module": "Broken"}"""))
                .isEqualTo(
                    "The module `Broken`, or one that it imports, does not compile now, so it has no code: 1 error\n" +
                        "  COMPILER-43: Type mismatch: \"Int\" expected, \"String\" found.\nxtc_diagnostics lists the errors.",
                )
            assertThat(directory.resolve("build")).doesNotExist()
        }
    }

    @Test
    fun `a new project is made in a new folder of the workspace, and the server finds its modules`() {
        // an editor's files in the folder, which the creator leaves be, are not among those that it wrote
        Files.createDirectories(directory.resolve("Demo/.idea"))
        Files.writeString(directory.resolve("Demo/.idea/workspace.xml"), "<project/>\n")
        withTools(directory, setOf(ToolGroup.PROJECT)) { _, tools ->
            assertThat(tools.text(XTC_NEW_PROJECT, """{"path": "Demo"}"""))
                .isEqualTo(
                    created("the application project `Demo`", "Demo") +
                        "Modules:\n  Demo  Demo/src/main/x/Demo.x\n  DemoTest  Demo/src/test/x/DemoTest.x\n" + files("Demo"),
                )
            assertThat(tools.error(XTC_NEW_PROJECT, """{"path": "Demo"}""")).endsWith("Demo' already exists and is not empty")
            assertThat(tools.error(XTC_NEW_PROJECT, """{"path": "bad-name"}""")).startsWith("Module name 'bad-name' ")
            assertThat(tools.error(XTC_NEW_PROJECT, """{"path": "../Outside"}"""))
                .startsWith("`../Outside` is no new folder inside the workspace folders: ")
            assertThat(directory.resolveSibling("Outside")).doesNotExist()
            assertThat(tools.error(XTC_NEW_PROJECT, """{"path": "."}""")).startsWith("`.` is no new folder inside the workspace folders: ")

            // a second project of several modules names its modules as the first does, so neither project's modules compile
            assertThat(tools.text(XTC_NEW_PROJECT, """{"path": "One", "multiModule": true}""")).contains("Modules:\n  app  ")
            assertThat(tools.text(XTC_NEW_PROJECT, """{"path": "Two", "multiModule": true}"""))
                .isEqualTo(
                    created("the multi-module application project `Two`", "Two") +
                        listOf("app/src/main/x/app", "app/src/test/x/appTest", "lib/src/main/x/lib", "lib/src/test/x/libTest")
                            .joinToString("") { "Not compiled, as they declare the same module: `One/$it.x`, `Two/$it.x`.\n" } +
                        files("Two"),
                )
            // of the files that declare a module twice, only the name's
            assertThat(tools.error(XTC_DISASSEMBLE, """{"module": "app"}"""))
                .isEqualTo(
                    "No module of the workspace or its libraries is named `app`; xtc_status lists the workspace's.\n" +
                        "Not compiled, as they declare the same module: `One/app/src/main/x/app.x`, `Two/app/src/main/x/app.x`.",
                )
        }
    }

    /** The first line of a new project's answer, which counts the files that [folder] has, but for an editor's, and a blank line. */
    private fun created(
        project: String,
        folder: String,
    ) = "Created $project, a Gradle build with the XTC plugin: ${written(folder).size} files.\n\n"

    /** The files part of a new project's answer: what [folder] has now, but for an editor's files. */
    private fun files(folder: String) = "\nFiles:\n" + written(folder).joinToString("") { "  $it\n" }

    private fun written(folder: String): List<String> =
        Files.walk(directory.resolve(folder)).use { paths ->
            paths
                .filter { Files.isRegularFile(it) }
                .map { directory.relativize(it).toString().replace('\\', '/') }
                .filter { !it.contains("/.idea/") }
                .sorted()
                .toList()
        }

    private fun quoted(text: String) = JsonPrimitive(text).toString()
}
