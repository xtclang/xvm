package org.xvm.lsp.mcp

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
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
                .isEqualTo(
                    "Supertypes of `Shapes:Square` (Shapes.x:6), 3 levels deep:\n  Shapes:Shape  interface  Shapes.x:2\n$LIBRARY_TYPES",
                )
            assertThat(tools.text(XTC_HIERARCHY, """{"symbol": "Shapes:twice", "direction": "callers", "depth": 2}"""))
                .isEqualTo(
                    "Callers of `Shapes:twice` (Shapes.x:16), 2 levels deep:\n" +
                        "  total  method  Shapes.x:11, calls it at line 13\n" +
                        "  countdown  method  Shapes.x:18, calls it at line 18\n" +
                        "    countdown  method  Shapes.x:18, calls it at line 18  (already above: not followed)\n" +
                        BOUND,
                )
            assertThat(tools.text(XTC_HIERARCHY, """{"symbol": "Shapes:total", "direction": "callees"}"""))
                .isEqualTo(
                    "Callees of `Shapes:total` (Shapes.x:11):\n" +
                        "  area  method  Shapes.x:8, called at line 13\n" +
                        "  twice  method  Shapes.x:16, called at line 13\n" +
                        "Calls of a library's methods are left out. $BOUND",
                )
            assertThat(tools.text(XTC_HIERARCHY, """{"symbol": "Shapes:done", "direction": "callers"}"""))
                .isEqualTo("`Shapes:done` (Shapes.x:33) has no callers in the workspace.\n$BOUND")
            assertThat(tools.text(XTC_HIERARCHY, """{"symbol": "Shapes:Square", "direction": "subtypes"}"""))
                .isEqualTo("`Shapes:Square` (Shapes.x:6) has no subtypes in the workspace.\n")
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
                .endsWith(") is a library's. $LIBRARY_FOLLOWED")
            // a library's type, in the workspace; and one that nothing there extends or names
            assertThat(tools.text(XTC_HIERARCHY, """{"symbol": "ecstasy:Closeable", "direction": "subtypes"}"""))
                .startsWith("Subtypes of `ecstasy:Closeable` (")
                .endsWith(") in the workspace:\n  Shapes:Album  class  Shapes.x:24\n")
            assertThat(tools.text(XTC_HIERARCHY, """{"symbol": "ecstasy:maps.HashMap", "direction": "subtypes"}"""))
                .endsWith(") has no subtypes in the workspace.\n")
            assertThat(tools.error(XTC_HIERARCHY, """{"symbol": "ecstasy:Closeable.close", "direction": "subtypes"}"""))
                .endsWith(") is no type. $LIBRARY_FOLLOWED")
            // a library's method, whose callers in the workspace are followed, and its callees not
            assertThat(tools.text(XTC_HIERARCHY, """{"symbol": "ecstasy:Closeable.close", "direction": "callers", "depth": 2}"""))
                .startsWith("Callers of `ecstasy:Closeable.close` (")
                .endsWith(
                    ") in the workspace, 2 levels deep:\n" +
                        "  finish  method  Shapes.x:29, calls it at line 30\n" +
                        "    done  method  Shapes.x:33, calls it at line 34\n" +
                        BOUND,
                )
            // and one that nothing there calls, nor names its type; a library's type has no callers
            assertThat(tools.text(XTC_HIERARCHY, """{"symbol": "ecstasy:collections.Collection.contains", "direction": "callers"}"""))
                .endsWith(") has no callers in the workspace.\n$BOUND")
            assertThat(tools.error(XTC_HIERARCHY, """{"symbol": "ecstasy:Closeable", "direction": "callers"}"""))
                .contains(") is no method or function. ")
            assertThat(tools.error(XTC_HIERARCHY, """{"symbol": "ecstasy:Closeable.close", "direction": "callees"}"""))
                .endsWith(") is a library's. $LIBRARY_FOLLOWED")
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
            assertThat(tools.text(XTC_IMPLEMENTATIONS, """{"symbol": "ecstasy:Closeable.close"}"""))
                .startsWith("1 implementation of `ecstasy:Closeable.close` (")
                .endsWith(") in 1 file.\n\nShapes.x\n  26:14  void close(Exception? cause = Null) {}\n")

            assertThat(tools.text(XTC_INFERRED_TYPES, """{"path": "Shapes.x"}"""))
                .isEqualTo(
                    "3 inferred types in `Shapes.x`.\n  12:19  square: Square    val square = new Square(3);\n" +
                        "  37:45  v: Int    $DOUBLED\n  37:45  returns Int    $DOUBLED\n",
                )
            assertThat(tools.text(XTC_INFERRED_TYPES, """{"path": "Shapes.x", "line": 12, "endLine": 12, "detail": "concise"}"""))
                .isEqualTo("1 inferred type in line 12 of `Shapes.x`.\n  12:19  square: Square\n")
            assertThat(tools.text(XTC_INFERRED_TYPES, """{"path": "Shapes.x", "line": 1, "endLine": 3}"""))
                .isEqualTo(
                    "No inferred types in lines 1 to 3 of `Shapes.x`: each declaration there names its type, or it does not " +
                        "compile ($XTC_DIAGNOSTICS lists its errors).",
                )
            assertThat(
                tools.error(XTC_INFERRED_TYPES, """{"path": "Shapes.x", "line": 99}"""),
            ).isEqualTo("`line` is an integer from 1 to 38, not 99")
            assertThat(tools.error(XTC_INFERRED_TYPES, """{"path": "Shapes.x", "line": 5, "endLine": 4}"""))
                .isEqualTo("`endLine` is an integer from 5 to 38, not 4")
            assertThat(tools.error(XTC_INFERRED_TYPES, """{"path": "."}""")).isEqualTo("`.` is no Ecstasy (.x) file.")
        }
    }

    @Test
    fun `a type's members are listed by kind, the inherited ones with the type they come from`() {
        Files.writeString(directory.resolve("Shapes.x"), SHAPES)
        withTools { tools ->
            assertThat(tools.text(XTC_MEMBERS, """{"symbol": "Square", "scope": "own"}"""))
                .isEqualTo(
                    "`Shapes:Square`: 3 members at public access, its own, compiled from its sources as they are now:\n" +
                        "\nProperties\n  Int64 side\n\nConstructors\n  construct(Int64 side)\n\nMethods\n  Int64 area()\n",
                )
            assertThat(tools.text(XTC_MEMBERS, """{"symbol": "Shapes:Shape"}"""))
                .isEqualTo(
                    "`Shapes:Shape`: 5 members at public access, 4 of them inherited, compiled from its sources as they are now:\n" +
                        "\nMethods\n" +
                        "  Int64 area()  (abstract)\n" +
                        "  Boolean equals(Comparable that)  (from ecstasy:Comparable)\n" +
                        "  immutable Object makeImmutable()  (from ecstasy:Object)\n" +
                        "  String toString()  (from ecstasy:Object)\n" +
                        "\nFunctions\n" +
                        "  <CompileType extends Object> Boolean equals(CompileType o1, CompileType o2)  (from ecstasy:Object)\n",
                )
            assertThat(tools.text(XTC_MEMBERS, """{"symbol": "Square", "detail": "concise"}"""))
                .endsWith(
                    "\nProperties: side\n\nConstructors: construct\n\nMethods: area, equals, makeImmutable, toString\n\nFunctions: equals\n",
                )
            val collection = tools.text(XTC_MEMBERS, """{"symbol": "ecstasy:collections.Collection"}""")
            assertThat(collection)
                .startsWith("`ecstasy:collections.Collection`: ")
                .contains("the XDK library that the language server bundles:\n\nType parameters\n  Element\n")
                .contains("\n  conditional Element any(function Boolean(Element) match = …)\n")
                .contains("\n  Appender<Element> ensureCapacity(Int64 count)  (from ecstasy:Appender)\n")
            // Collection's add caps Appender's, which is not listed
            assertThat(collection.lines().filter { " add(" in it }).hasSize(1)
            assertThat(tools.text(XTC_MEMBERS, """{"symbol": "Album", "scope": "own"}"""))
                .contains("\n  void close(Exception? cause = …)\n")
            assertThat(tools.text(XTC_MEMBERS, """{"symbol": "Tally", "scope": "own"}"""))
                .contains("\n  void add(ecstasy:maps.HasherMap<String, Int64> counts, (Int64 | String) label, Int64 times = …)\n")
            // a module, whose type takes the properties of the core library's Module
            assertThat(tools.text(XTC_MEMBERS, """{"symbol": "Shapes"}"""))
                .contains("\n  Int64 total()\n")
                .contains("  (from ecstasy:reflect.Module)\n")
            assertThat(tools.error(XTC_MEMBERS, """{"symbol": "Shapes:twice"}"""))
                .isEqualTo("`Shapes:twice` names no type, but a method; $XTC_DESCRIBE describes it.")
        }
    }

    @Test
    fun `at picks a type of one of two modules whose unqualified names are the same`() {
        for ((folder, field) in listOf("east" to "Int crates", "west" to "String label")) {
            Files.writeString(
                Files.createDirectories(directory.resolve(folder)).resolve("Shop.x"),
                "module Shop.$folder.org {\n    class Cart($field) {}\n}\n",
            )
        }
        withTools { tools ->
            assertThat(tools.text(XTC_MEMBERS, """{"symbol": "Shop:Cart", "at": "west/Shop.x:2", "scope": "own"}"""))
                .contains("\nProperties\n  String label\n")
        }
    }

    @Test
    fun `a type's members come from the modules that it imports as they are now`() {
        val lib = directory.resolve("Lib.x")
        Files.writeString(lib, LIB)
        Files.writeString(
            directory.resolve("App.x"),
            "module App {\n    package lib import Lib;\n\n    class Child extends lib.Base {}\n}\n",
        )
        withTools { tools ->
            assertThat(tools.text(XTC_MEMBERS, """{"symbol": "App:Child"}"""))
                .contains("\n  Int64 size()  (from Lib:Base)\n")
                .doesNotContain("secret", "peek")
            assertThat(tools.text(XTC_MEMBERS, """{"symbol": "Lib:Base", "access": "private", "scope": "own"}"""))
                .isEqualTo(
                    "`Lib:Base`: 4 members at private access, its own, compiled from its sources as they are now:\n" +
                        "\nProperties\n  Int64 secret  (private)\n\nConstructors\n  construct()\n" +
                        "\nMethods\n  Int64 peek()  (protected)\n  Int64 size()\n",
                )
            // an edit on disk, which the module that imports it sees
            Files.writeString(lib, LIB.replace("Int size() = 0;", "Int size() = 0;\n        Int width() = 1;"))
            assertThat(tools.text(XTC_MEMBERS, """{"symbol": "App:Child"}""")).contains("\n  Int64 width()  (from Lib:Base)\n")
            // and none of an earlier compile once the module that it imports does not compile
            Files.writeString(lib, LIB.replace("Int size() = 0;", "Int size() = \"none\";"))
            assertThat(tools.error(XTC_MEMBERS, """{"symbol": "App:Child"}"""))
                .startsWith("No declaration that could be searched is named `App:Child`")
                .endsWith(
                    "\nNot searched, as each does not compile or imports a module that does not: App, Lib. $XTC_DIAGNOSTICS says why.",
                )
        }
    }

    private fun withTools(test: (Map<String, McpTool>) -> Unit) = withTools(directory, setOf(ToolGroup.EXPLORE)) { _, tools -> test(tools) }

    private companion object {
        const val LIBRARY_TYPES = "A library's types are left out; $XTC_MEMBERS lists what the type takes from each.\n"
        const val BOUND =
            "A call is one of the method that the compiler binds it to, such as an interface's, and not of those that override " +
                "it; calls by an operator are left out.\n"

        // a parameter's type, and the lambda's, at the same place
        const val DOUBLED = "Int doubled(Int[] values) = values.map(v->v * 2).size;"

        const val LIBRARY_FOLLOWED =
            "Of a library's declarations, only a type's `subtypes` and a method's `callers` in the workspace are followed; " +
                "$XTC_REFERENCES lists what uses one."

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

                class Tally {
                    void add(ecstasy.maps.HasherMap<String, Int> counts, Int | String label, Int times = 1) {}
                }

                class Album implements Closeable {
                    @Override
                    void close(Exception? cause = Null) {}
                }

                void finish(Closeable resource) {
                    resource.close();
                }

                void done() {
                    finish(new Album());
                }

                $DOUBLED
            }
            """.trimIndent() + "\n"

        val LIB =
            """
            module Lib {
                class Base {
                    Int size() = 0;
                    private Int secret = 3;
                    protected Int peek() = secret;
                }
            }
            """.trimIndent() + "\n"
    }
}
