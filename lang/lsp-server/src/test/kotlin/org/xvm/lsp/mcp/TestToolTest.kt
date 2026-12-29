package org.xvm.lsp.mcp

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.xvm.lsp.Slow
import org.xvm.testing.awaited
import java.util.concurrent.CompletableFuture

/**
 * `xtc_test` over modules with tests, as a model calls it. It starts more programs than any other test of the tools, and
 * has a class of its own so that the others need not wait for it: Gradle runs a class in one JVM.
 */
class TestToolTest : RunToolsTestBase() {
    @Test
    @Slow
    fun `xtc_test runs a module's tests, or those that its selectors select, and says each failure with its message and place`() {
        // the message names xunit, as a user's may, which hides no frame
        write("Mathy.x", MATHY.replace("one and one are not three", "not three, says xunit"))
        write("Shop.x", SHOP)
        withTools { workspace, tools ->
            // every module's that has tests; a failure has its message, its place and its stack down to the test
            assertThat(tools.text(XTC_TEST, """{"wait": $MAX_WAIT}"""))
                .startsWith("Tests of `Mathy`: 2 passed, 1 failed, in ")
                .contains("\n✗ fails  Mathy.x:8\n    not three, says xunit\n", "\n    at fails() (Mathy.x:10)\n\nThe run's output, ")
                .contains("\nTests of `Shop`: 1 passed, 1 failed, in ", "\n✗ shouldFail  Shop.x:38\n")
                .doesNotContain("executor.", "inside works")
            assertThat(tools.text(XTC_TEST, """{"module": "Mathy", "tests": ["adds", "Inner"], "output": true, "wait": $MAX_WAIT}"""))
                .startsWith("Tests of `Mathy`: 2 passed, in ")
                .contains("\nOutput:\n", "inside works")
            // a test that never ends is stopped once `wait` runs out, whether it started by then or not
            write("Loops.x", LOOPS)
            assertThat(tools.text(XTC_TEST, """{"module": "Loops", "wait": 1}""")).contains("`wait`, 1 s, ran out")

            // a cancel, as when the client is gone, ends the call and the program whose test still runs
            val finished = CompletableFuture<Unit>()
            val call = call("""{"module": "Loops"}""") { message -> if (message.startsWith("loops")) finished.complete(Unit) }
            workspace.endsPrograms({ finished.awaited("the first test to finish") }) { interrupted(tools.getValue(XTC_TEST), call, it) }
        }
    }

    private companion object {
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
