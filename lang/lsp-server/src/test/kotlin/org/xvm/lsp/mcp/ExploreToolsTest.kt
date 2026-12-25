package org.xvm.lsp.mcp

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.adapter.CompilerTestSupport
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.testing.awaited
import java.nio.file.Files
import java.nio.file.Path

/** The explore group's tools, over a module with an interface, a class that implements it and calls between them. */
class ExploreToolsTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `the hierarchies follow types and calls, a recursive call once, and refuse what has none`() {
        Files.writeString(directory.resolve("Shapes.x"), SHAPES)
        withTools { tools ->
            assertThat(tools.text(XTC_HIERARCHY, """{"symbol": "Shapes:Shape", "direction": "subtypes"}"""))
                .isEqualTo("Subtypes of `Shapes:Shape` (Shapes.x:2):\n  Shapes:Square  class  Shapes.x:6\n")
            assertThat(tools.text(XTC_HIERARCHY, """{"symbol": "Square", "direction": "supertypes", "depth": 3}"""))
                .isEqualTo("Supertypes of `Shapes:Square` (Shapes.x:6), 3 levels deep:\n  Shapes:Shape  interface  Shapes.x:2\n")
            assertThat(tools.text(XTC_HIERARCHY, """{"symbol": "Shapes:twice", "direction": "callers", "depth": 2}"""))
                .isEqualTo(
                    "Callers of `Shapes:twice` (Shapes.x:16), 2 levels deep:\n" +
                        "  total  method  Shapes.x:11, calls it at line 13\n" +
                        "  countdown  method  Shapes.x:18, calls it at line 18\n" +
                        "    countdown  method  Shapes.x:18, calls it at line 18  (already above: not followed)\n",
                )
            assertThat(tools.text(XTC_HIERARCHY, """{"symbol": "Shapes:total", "direction": "callees"}"""))
                .isEqualTo(
                    "Callees of `Shapes:total` (Shapes.x:11):\n" +
                        "  area  method  Shapes.x:8, called at line 13\n" +
                        "  twice  method  Shapes.x:16, called at line 13\n",
                )
            assertThat(tools.text(XTC_HIERARCHY, """{"symbol": "Shapes:Square", "direction": "subtypes"}"""))
                .isEqualTo("`Shapes:Square` (Shapes.x:6) has no subtypes in the workspace.")
            assertThat(tools.error(XTC_HIERARCHY, """{"symbol": "Shapes:total", "direction": "subtypes"}"""))
                .isEqualTo(
                    "`Shapes:total` (Shapes.x:11) is no type. A type has `supertypes` and `subtypes`; a method or function has " +
                        "`callers` and `callees`.",
                )
            assertThat(tools.error(XTC_HIERARCHY, """{"symbol": "Shapes:Shape", "direction": "callers"}"""))
                .isEqualTo(
                    "`Shapes:Shape` (Shapes.x:2) is no method or function. A method or function has `callers` and `callees`; a " +
                        "type has `supertypes` and `subtypes`.",
                )
            assertThat(tools.error(XTC_HIERARCHY, """{"symbol": "HashMap", "direction": "supertypes"}"""))
                .startsWith("`ecstasy:maps.HashMap` (")
                .endsWith(") is a library's. The language server follows the hierarchies of the workspace's declarations only.")
            assertThat(tools.error(XTC_HIERARCHY, """{"symbol": "Shapes:Shape"}""")).isEqualTo("`direction` is missing")
            assertThat(tools.error(XTC_HIERARCHY, """{"symbol": "Shapes:Shape", "direction": "up"}"""))
                .isEqualTo("`direction` is one of `supertypes`, `subtypes`, `callers`, `callees`, not \"up\"")
        }
    }

    @Test
    fun `implementations and inferred types are listed by place`() {
        Files.writeString(directory.resolve("Shapes.x"), SHAPES)
        withTools { tools ->
            assertThat(tools.text(XTC_IMPLEMENTATIONS, """{"symbol": "Shape.area"}"""))
                .isEqualTo(
                    "1 implementation of `Shapes:Shape.area` (Shapes.x:3) in 1 file.\n\nShapes.x\n  8:13  Int area() = side * side;\n",
                )
            assertThat(tools.text(XTC_IMPLEMENTATIONS, """{"symbol": "Shapes:Shape", "detail": "concise"}"""))
                .isEqualTo("1 implementation of `Shapes:Shape` (Shapes.x:2) in 1 file.\n  Shapes.x  6:11\n")
            assertThat(tools.text(XTC_IMPLEMENTATIONS, """{"symbol": "Shapes:twice"}"""))
                .isEqualTo("No implementations of `Shapes:twice` (Shapes.x:16).")

            assertThat(tools.text(XTC_INFERRED_TYPES, """{"path": "Shapes.x"}"""))
                .isEqualTo("1 inferred type in `Shapes.x`.\n  12:19  square: Square    val square = new Square(3);\n")
            assertThat(tools.text(XTC_INFERRED_TYPES, """{"path": "Shapes.x", "line": 12, "endLine": 12, "detail": "concise"}"""))
                .isEqualTo("1 inferred type in line 12 of `Shapes.x`.\n  12:19  square: Square\n")
            assertThat(tools.text(XTC_INFERRED_TYPES, """{"path": "Shapes.x", "line": 1, "endLine": 3}"""))
                .isEqualTo(
                    "No inferred types in lines 1 to 3 of `Shapes.x`: each declaration there names its type, or it does not " +
                        "compile ($XTC_DIAGNOSTICS lists its errors).",
                )
            assertThat(
                tools.error(XTC_INFERRED_TYPES, """{"path": "Shapes.x", "line": 99}"""),
            ).isEqualTo("`line` is an integer from 1 to 19, not 99")
            assertThat(tools.error(XTC_INFERRED_TYPES, """{"path": "Shapes.x", "line": 5, "endLine": 4}"""))
                .isEqualTo("`endLine` is an integer from 5 to 19, not 4")
            assertThat(tools.error(XTC_INFERRED_TYPES, """{"path": "."}""")).isEqualTo("`.` is no Ecstasy (.x) file.")
        }
    }

    private fun withTools(test: (Map<String, McpTool>) -> Unit) {
        CompilerTestSupport.configure()
        McpWorkspace(listOf(directory.toFile().canonicalFile)) { XdkAdapter() }.use { workspace ->
            workspace.firstDiagnostics.awaited("the workspace's first diagnostics")
            test(tools(workspace, setOf(ToolGroup.EXPLORE)))
        }
    }

    private companion object {
        val SHAPES =
            """
            module Shapes {
                interface Shape {
                    Int area();
                }

                class Square(Int side) implements Shape {
                    @Override
                    Int area() = side * side;
                }

                Int total() {
                    val square = new Square(3);
                    return square.area() + twice(2);
                }

                Int twice(Int n) = n * 2;

                Int countdown(Int n) = n == 0 ? twice(0) : countdown(n - 1);
            }
            """.trimIndent() + "\n"
    }
}
