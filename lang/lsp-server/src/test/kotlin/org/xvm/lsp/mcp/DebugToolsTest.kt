package org.xvm.lsp.mcp

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.Slow
import org.xvm.lsp.adapter.CompilerTestSupport
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.run.LIVELOCK_DEBUG_LIMITS
import org.xvm.lsp.run.LIVELOCK_LIMITS
import org.xvm.testing.awaitUntil
import org.xvm.testing.awaited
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
            val breakpoints =
                """[{"path": "Shop.x", "line": 11, "condition": "price >= 20"}, {"path": "Shop.x", "line": 11}, """ +
                    """{"path": "Shop.x", "line": 2}, {"path": "Shop.x", "line": 10, "log": "adds {price}"}]"""
            val first = tools.text(XTC_DEBUG, """{"module": "Shop", "breakpoints": $breakpoints, "wait": $MAX_WAIT}""")
            assertThat(first)
                .startsWith("`Shop` stopped at a breakpoint, in `Cart.add`, Shop.x:11.\n")
                .contains("\n> 11 |             total += price;\n", "\n  price: Int = 20\n")
                .contains("\nStack, by `frame`:\n  1 `Cart.add`, Shop.x:11\n  2 `Shop.run`, Shop.x:23\n")
                .contains("\nThe breakpoint at Shop.x:2 stops nowhere: ", "\nThe breakpoint at Shop.x:11 has no effect: line 11 has ")
                .contains("adds 10\n", "adds 20\n")
            val id = debugId(first)

            // other exceptions leave the breakpoints as they are, and what the first answer said of those is not said again
            assertThat(tools.text(XTC_DEBUG, """{"debugId": "$id", "exceptions": ["OutOfBounds", "Nonsense"], "wait": $MAX_WAIT}"""))
                .startsWith("`Shop` stopped at a breakpoint, in `Cart.add`, Shop.x:11.\n")
                .contains("\n  price: Int = 30\n", "\nNo class of the workspace or its libraries is named `Nonsense`, ")
                .doesNotContain("stops nowhere", "has no effect", "`OutOfBounds`")

            assertThat(tools.text(XTC_EVALUATE, """{"debugId": "$id"}"""))
                .startsWith("In `Cart.add`, Shop.x:11:\n")
                .contains("\n  count: Int = 3\n  total: Int = 30\n", "\nprice: Int = 30\n")
            // reading runs no code, so a call has a value only when it may run
            assertThat(tools.text(XTC_EVALUATE, """{"debugId": "$id", "frame": 2, "expressions": ["i * 2", "cart.average()"]}"""))
                .startsWith("In `Shop.run`, Shop.x:23:\ni * 2: Int = 6\ncart.average(): no value: ")
            assertThat(tools.text(XTC_EVALUATE, """{"debugId": "$id", "frame": 2, "expressions": ["cart.average()"], "run": true}"""))
                .isEqualTo("In `Shop.run`, Shop.x:23:\ncart.average(): Int = 10\n")
            assertThat(tools.error(XTC_EVALUATE, """{"debugId": "$id", "frame": 3}""")).contains("`frame`")
            // an answer that gets too long names what it left out, which it did not evaluate either
            val long = List(50) { "\"\\\"${"x".repeat(290)}\\\"\"" }
            assertThat(tools.text(XTC_EVALUATE, """{"debugId": "$id", "expressions": [${long.joinToString()}, "price"]}"""))
                .hasSizeLessThan(TEXT_LIMIT)
                .contains("\nNot read, as the answer is long: `\"xxx")
                .doesNotContain("price: Int")

            assertThat(tools.text(XTC_DEBUG, """{"debugId": "$id", "action": "over", "wait": $MAX_WAIT}"""))
                .startsWith("`Shop` stopped after the step, in `Shop.run`, Shop.x:25.\n")
            // new breakpoints take the place of those before; nothing catches the exception, which stops the program too
            assertThat(tools.text(XTC_DEBUG, """{"debugId": "$id", "breakpoints": [{"method": "Cart.average"}], "wait": $MAX_WAIT}"""))
                .startsWith("`Shop` stopped at a function breakpoint, in `Cart.average`, Shop.x:15.\n")
            assertThat(tools.text(XTC_DEBUG, """{"debugId": "$id", "breakpoints": [], "wait": $MAX_WAIT}"""))
                .startsWith("`Shop` stopped at an exception, OutOfBounds: ")
                .contains("in `Cart.average`, Shop.x:15.\n", "\nOutput:\naverage 20\n")
            assertThat(tools.text(XTC_DEBUG, """{"debugId": "$id", "wait": $MAX_WAIT}"""))
                .startsWith("`Shop` ended: Unhandled application exception: OutOfBounds: ")
                .doesNotContain("debugId")
            assertThat(tools.error(XTC_DEBUG, """{"debugId": "$id"}""")).startsWith("No debug session has the ID `$id`: ")
        }
    }

    @Test
    @Slow
    fun `a test that fails stops where it throws, and a program that runs on is paused and stopped`() {
        withTools { tools ->
            val failing =
                tools.text(
                    XTC_DEBUG,
                    """{"module": "Shop", "tests": ["averages"], "breakpoints": [{"path": "Shop.x", "line": 33}], """ +
                        """"exceptions": ["IllegalState"], "wait": $MAX_WAIT}""",
                )
            assertThat(
                failing,
            ).startsWith("`Shop` stopped at a breakpoint, in `Shop.averages`, Shop.x:33.\n").doesNotContain("Changed since")
            // other breakpoints leave the exceptions as they are; the program runs the code that it was built from
            Files.writeString(directory.resolve("Shop.x"), "$SHOP// changed\n")
            assertThat(tools.text(XTC_DEBUG, """{"debugId": "${debugId(failing)}", "breakpoints": [], "wait": $MAX_WAIT}"""))
                .startsWith("`Shop` stopped at an exception, IllegalState: ")
                // the frames of xunit, which called the test, are only counted
                .containsPattern("\nStack, by `frame`:\n {2}1 `Shop.averages`, Shop.x:34\n {2}… \\d+ more\n")
                .contains("\nChanged since the program was built, which still runs the code from before: Shop.x. ")
            assertThat(tools.text(XTC_DEBUG, """{"debugId": "${debugId(failing)}", "wait": $MAX_WAIT}"""))
                .startsWith("`Shop` ended with the exit code 1.\n\nTests of `Shop`: 1 failed, in ")
                .contains("\n✗ averages  Shop.x:30\n")

            // tests that a call stops did not break off by themselves
            val stopped =
                tools.text(
                    XTC_DEBUG,
                    """{"module": "Shop", "tests": [], "breakpoints": [{"path": "Shop.x", "line": 33}], "wait": $MAX_WAIT}""",
                )
            assertThat(tools.text(XTC_STATUS)).contains("\n  Shop  $XTC_DEBUG with debugId ${debugId(stopped)}\n")
            assertThat(tools.text(XTC_DEBUG, """{"debugId": "${debugId(stopped)}", "action": "stop"}"""))
                .startsWith("`Shop` was stopped.\n")
                .contains("\n… averages  Shop.x:30\n    had not finished when the run ended\n")

            Files.writeString(directory.resolve("Spin.x"), SPIN)
            val spinning = """{"module": "Spin", "breakpoints": [{"path": "Spin.x", "line": 5}], "wait": $MAX_WAIT}"""
            val id = debugId(tools.text(XTC_DEBUG, spinning))
            assertThat(tools.text(XTC_DEBUG, """{"debugId": "$id", "breakpoints": [], "wait": 0}""")).startsWith("`Spin` still runs.\n")
            assertThat(tools.error(XTC_EVALUATE, """{"debugId": "$id"}""")).startsWith("`Spin` is not stopped: ")
            assertThat(
                tools.error(XTC_DEBUG, """{"debugId": "$id", "action": "over"}"""),
            ).startsWith("`Spin` runs, and is stopped nowhere: ")
            assertThat(
                tools.text(XTC_DEBUG, """{"debugId": "$id", "action": "pause", "wait": $MAX_WAIT}"""),
            ).startsWith("`Spin` stopped as paused, in `Spin.run`, ")

            // a cancelled call ends the code that it runs, which would never end, so that the next one's code can run
            val endless = call("""{"debugId": "$id", "expressions": ["forever()"], "run": true}""")
            interrupted(tools.getValue(XTC_EVALUATE), endless) {
                awaitUntil("the code runs") { "forever" in debugged.find(id).output.unread() }
            }
            assertThat(
                tools.text(XTC_EVALUATE, """{"debugId": "$id", "expressions": ["two()"], "run": true}"""),
            ).contains("two(): Int = 2\n")
            assertThat(
                tools.text(XTC_DEBUG, """{"debugId": "$id", "action": "stop"}"""),
            ).startsWith("`Spin` was stopped, and ended with the exit code 143.\n")
        }
    }

    @Test
    fun `the tools refuse the arguments that they cannot take, before anything builds, and say why a build failed`() {
        withTools { tools ->
            fun refused(arguments: String) = tools.error(XTC_DEBUG, arguments)
            assertThat(refused("{}")).isEqualTo("`module` is missing")
            assertThat(refused("""{"module": "Nope"}""")).startsWith("No module of the workspace is named `Nope`")
            assertThat(refused("""{"module": "Shop", "action": "over"}"""))
                .isEqualTo("`action` goes with a program that is debugged: give its `debugId`.")
            assertThat(refused("""{"debugId": "x", "module": "Shop"}""")).isEqualTo("`module` goes with a new program, not with `debugId`.")
            assertThat(refused("""{"debugId": "x"}""")).startsWith("No debug session has the ID `x`: ")
            assertThat(refused("""{"module": "Shop", "tests": ["nope"]}""")).startsWith("No test of `Shop` has the selector `nope`")
            assertThat(
                refused("""{"module": "Shop", "tests": [], "method": "run"}"""),
            ).startsWith("`method` goes with the module's entry method")
            assertThat(refused("""{"module": "Shop", "exceptions": ["ecstasy.OutOfBounds"]}"""))
                .isEqualTo("`exceptions` takes a class by its simple name, as `OutOfBounds`, not \"ecstasy.OutOfBounds\"")
            assertThat(refused("""{"module": "Shop", "breakpoints": [{"method": "Cart.add", "line": 1}]}"""))
                .startsWith("A breakpoint is at a `path` and `line`, or in a `method`: ")
            assertThat(refused("""{"module": "Shop", "breakpoints": [{"path": "Shop.x"}]}""")).isEqualTo("`line` is missing")
            assertThat(refused("""{"module": "Shop", "breakpoints": [{"path": "No.x", "line": 1}]}""")).startsWith("`No.x` is no file")
            assertThat(refused("""{"module": "Shop", "breakpoints": [{"path": "Shop.x", "line": 1, "column": 2}]}"""))
                .startsWith("Unknown arguments `column`: it takes `path`, `line`, ")
            assertThat(refused("""{"module": "Shop", "breakpoints": [{"line": 1}]}"""))
                .startsWith("A breakpoint is at a `path` and `line`, or in a `method`: ")
            assertThat(tools.error(XTC_EVALUATE, """{"debugId": "x"}""")).startsWith("No debug session has the ID `x`: ")

            Files.writeString(directory.resolve("Broken.x"), "module Broken {\n    Int n = \"text\";\n}\n")
            assertThat(tools.text(XTC_DEBUG, """{"module": "Broken"}"""))
                .startsWith("`Broken` did not run: its build failed.\n\n")
                .contains("Broken.x:2")
        }
    }

    private fun withTools(test: McpWorkspace.(Map<String, McpTool>) -> Unit) {
        CompilerTestSupport.configure()
        OwnWorkspace(listOf(directory.toFile().canonicalFile), LIVELOCK_LIMITS, LIVELOCK_DEBUG_LIMITS) { XdkAdapter() }.use { workspace ->
            workspace.firstDiagnostics.awaited("the workspace's first diagnostics")
            workspace.test(tools(workspace, setOf(ToolGroup.DEBUG)))
        }
    }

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

                Int two() = 2;

                Int forever() {
                    @Inject Console console;
                    console.print("forever");
                    Int n = 0;
                    while (n >= 0) {
                        n = 1 - n;
                    }
                    return n;
                }
            }
            """.trimIndent() + "\n"
    }
}
