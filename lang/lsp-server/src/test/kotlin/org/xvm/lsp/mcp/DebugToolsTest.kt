package org.xvm.lsp.mcp

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.Slow
import java.nio.file.Files
import java.nio.file.Path

/** The debug group's tools, over a module that divides by the size of an empty cart, and has a test that fails. */
class DebugToolsTest {
    @TempDir lateinit var directory: Path

    @BeforeEach
    fun write() {
        Files.writeString(directory.resolve("Shop.x"), SHOP)
    }

    @Test
    @Slow
    fun `a program stops at breakpoints and exceptions, steps, and has its variables and expressions read`() {
        withTools { tools ->
            val breakpoints = """[{"path": "Shop.x", "line": 11, "condition": "price == 30"}, {"path": "Shop.x", "line": 2}]"""
            val first = tools.text(XTC_DEBUG, """{"module": "Shop", "breakpoints": $breakpoints}""")
            assertThat(first)
                .startsWith("`Shop` stopped at a breakpoint, in `Cart.add`, Shop.x:11.\n")
                .contains("\n> 11 |             total += price;\n", "\n  price: Int = 30\n")
                .contains("\nStack, by `frame`:\n  1 `Cart.add`, Shop.x:11\n  2 `Shop.run`, Shop.x:23\n")
                .contains("\nThe breakpoint at Shop.x:2 stops nowhere: ")
            val id = debugId(first)

            assertThat(tools.text(XTC_EVALUATE, """{"debugId": "$id"}"""))
                .startsWith("In `Cart.add`, Shop.x:11:\n")
                .contains("\n  count: Int = 3\n  total: Int = 30\n", "\nprice: Int = 30\n")
            // reading runs no code, so a call has a value only when it may run
            assertThat(tools.text(XTC_EVALUATE, """{"debugId": "$id", "frame": 2, "expressions": ["i * 2", "cart.average()"]}"""))
                .startsWith("In `Shop.run`, Shop.x:23:\ni * 2: Int = 6\ncart.average(): no value: ")
            assertThat(tools.text(XTC_EVALUATE, """{"debugId": "$id", "frame": 2, "expressions": ["cart.average()"], "run": true}"""))
                .isEqualTo("In `Shop.run`, Shop.x:23:\ncart.average(): Int = 10\n")
            assertThat(tools.error(XTC_EVALUATE, """{"debugId": "$id", "frame": 3}""")).contains("`frame`")

            assertThat(tools.text(XTC_DEBUG, """{"debugId": "$id", "action": "over"}"""))
                .startsWith("`Shop` stopped after the step, in `Shop.run`, Shop.x:25.\n")
                // what the first answer said of a breakpoint is not said again
                .doesNotContain("stops nowhere")
            // new breakpoints take the place of those before; nothing catches the exception, which stops the program too
            assertThat(tools.text(XTC_DEBUG, """{"debugId": "$id", "breakpoints": []}"""))
                .startsWith("`Shop` stopped at an exception, OutOfBounds: ")
                .contains("in `Cart.average`, Shop.x:15.\n", "\nOutput:\naverage 20\n")
            assertThat(tools.text(XTC_DEBUG, """{"debugId": "$id"}"""))
                .startsWith("`Shop` ended with the exit code 1.\n")
                .doesNotContain("debugId")
            assertThat(tools.error(XTC_DEBUG, """{"debugId": "$id"}""")).startsWith("No debug session has the ID `$id`: ")
        }
    }

    @Test
    @Slow
    fun `a test that fails stops where it throws, and a program that runs on is paused and stopped`() {
        withTools { tools ->
            val failing = tools.text(XTC_DEBUG, """{"module": "Shop", "tests": ["averages"], "exceptions": ["IllegalState"]}""")
            assertThat(failing)
                .startsWith("`Shop` stopped at an exception, IllegalState: ")
                // the frames of xunit, which called the test, are only counted
                .containsPattern("\nStack, by `frame`:\n {2}1 `Shop.averages`, Shop.x:34\n {2}… \\d+ more\n")
            assertThat(tools.text(XTC_DEBUG, """{"debugId": "${debugId(failing)}"}"""))
                .startsWith("`Shop` ended with the exit code 1.\n✗ averages: ")

            Files.writeString(directory.resolve("Spin.x"), SPIN)
            val running = tools.text(XTC_DEBUG, """{"module": "Spin", "wait": 0}""")
            assertThat(running).startsWith("`Spin` still runs.\n")
            val id = debugId(running)
            assertThat(tools.error(XTC_EVALUATE, """{"debugId": "$id"}""")).startsWith("`Spin` is not stopped: ")
            assertThat(
                tools.error(XTC_DEBUG, """{"debugId": "$id", "action": "over"}"""),
            ).startsWith("`Spin` runs, and is stopped nowhere: ")
            assertThat(
                tools.text(XTC_DEBUG, """{"debugId": "$id", "action": "pause"}"""),
            ).startsWith("`Spin` stopped as paused, in `Spin.run`, ")
            assertThat(
                tools.text(XTC_DEBUG, """{"debugId": "$id", "action": "stop"}"""),
            ).startsWith("`Spin` ended with the exit code 143.\n")
        }
    }

    @Test
    fun `the tools refuse the arguments that they cannot take, before anything builds or starts`() {
        withTools { tools ->
            fun refused(arguments: String) = tools.error(XTC_DEBUG, arguments)
            assertThat(refused("{}")).isEqualTo("`module` is missing")
            assertThat(refused("""{"module": "Nope"}""")).startsWith("No module of the workspace is named `Nope`")
            assertThat(refused("""{"module": "Shop", "action": "over"}"""))
                .isEqualTo("`action` goes with a program that is debugged: give its `debugId`.")
            assertThat(refused("""{"debugId": "x", "module": "Shop"}""")).isEqualTo("`module` goes with a new program, not with `debugId`.")
            assertThat(refused("""{"debugId": "x"}""")).startsWith("No debug session has the ID `x`: ")
            assertThat(refused("""{"module": "Shop", "tests": ["nope"]}""")).startsWith("No test of `Shop` has the selector `nope`")
            assertThat(refused("""{"module": "Shop", "breakpoints": [{"path": "Shop.x"}]}""")).isEqualTo("`line` is missing")
            assertThat(refused("""{"module": "Shop", "breakpoints": [{"path": "No.x", "line": 1}]}""")).startsWith("`No.x` is no file")
            assertThat(refused("""{"module": "Shop", "breakpoints": [{"path": "Shop.x", "line": 1, "column": 2}]}"""))
                .startsWith("Unknown arguments `column`: it takes `path`, `line`, ")
            assertThat(refused("""{"module": "Shop", "breakpoints": [{"line": 1}]}"""))
                .startsWith("A breakpoint is at a `path` and `line`, or in a `method`: ")
            assertThat(tools.error(XTC_EVALUATE, """{"debugId": "x"}""")).startsWith("No debug session has the ID `x`: ")
        }
    }

    private fun withTools(test: (Map<String, McpTool>) -> Unit) = withTools(directory, setOf(ToolGroup.DEBUG)) { _, tools -> test(tools) }

    private companion object {
        /** The ID that an answer of xtc_debug says, of a program that has not ended. */
        fun debugId(answer: String): String =
            Regex("`debugId` `([^`]+)`").find(answer)?.groupValues?.get(1) ?: throw AssertionError("no debug ID in: $answer")

        val SHOP =
            """
            module Shop {
                package xunit import xunit.xtclang.org;
                import xunit.annotations.*;

                class Cart {
                    Int count = 0;
                    Int total = 0;

                    void add(Int price) {
                        count++;
                        total += price;
                    }

                    Int average() {
                        return total / count;
                    }
                }

                void run() {
                    @Inject Console console;
                    Cart cart = new Cart();
                    for (Int i : 1..3) {
                        cart.add(i * 10);
                    }
                    console.print(${'$'}"average {cart.average()}");
                    new Cart().average();
                }

                @Test
                void averages() {
                    Cart cart = new Cart();
                    cart.add(10);
                    cart.add(21);
                    assert cart.average() == 16;
                }
            }
            """.trimIndent() + "\n"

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
    }
}
