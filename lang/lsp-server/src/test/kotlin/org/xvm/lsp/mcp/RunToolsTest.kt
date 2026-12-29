package org.xvm.lsp.mcp

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.xvm.lsp.Slow
import org.xvm.lsp.protocol.BuildDiagnostic
import org.xvm.lsp.protocol.BuildResponse
import org.xvm.lsp.protocol.DocumentDiagnostics
import org.xvm.lsp.run.LIVELOCK_LIMITS
import org.xvm.testing.awaitUntil
import org.xvm.testing.awaited
import kotlin.time.Duration

/**
 * The tools that build and run the workspace's code, as a model calls them: `xtc_build` compiles its modules, and
 * `xtc_run` runs one, whose program may outlive the call. No program outlives a call that is cancelled, or the
 * workspace. [TestToolTest] runs tests by `xtc_test`.
 */
class RunToolsTest : RunToolsTestBase() {
    @Test
    fun `xtc_build builds a module, a folder's or all, into memory, and to files only when asked`() {
        write("Broken.x", BROKEN)
        write("lib/Good.x", "module Good {\n    Int answer() = 42;\n}\n")
        withTools { _, tools ->
            // compiled again with rebuild, and else reused from the compile before
            assertThat(tools.text(XTC_BUILD, """{"module": "Good", "rebuild": true}"""))
                .isEqualTo("The build succeeded: 1 module.\n  ✓ Good\n")
            assertThat(directory.resolve("build/xtc/embedded")).doesNotExist()
            assertThat(tools.text(XTC_BUILD, """{"module": "Good", "write": true}""")).isEqualTo(
                "The build succeeded: 1 module.\n  ✓ Good  build/xtc/embedded/lib/Good.xtc, reused: an earlier compile had the same sources\n",
            )
            assertThat(directory.resolve("build/xtc/embedded/lib/Good.xtc")).isRegularFile()
            assertThat(tools.text(XTC_BUILD))
                .startsWith("The build failed: 1 of 2 modules did not compile.\n  ✗ Broken\n  ✓ Good, reused: ")
                .contains("\n1 error:\n  Broken.x:3:17 error ")
                .endsWith("\n$XTC_DIAGNOSTICS lists the problems with their source lines.\n")
            assertThat(tools.text(XTC_BUILD, """{"folder": "."}""")).startsWith("The build failed: 1 of 2 modules did not compile.\n")

            assertThat(tools.error(XTC_BUILD, """{"module": "Bad"}"""))
                .isEqualTo("No module of the workspace is named `Bad`; its modules: Broken, Good.")
            assertThat(tools.error(XTC_BUILD, """{"folder": "lib"}""")).startsWith("`lib` is no workspace folder; they are ")
            assertThat(tools.error(XTC_BUILD, """{"module": "Good", "folder": "."}"""))
                .isEqualTo("Give `module` or `folder`, or neither for every module.")

            // what a build leaves out is said, and why nothing was built
            write("Broken.x", "module Good {}\n")
            write("lost/Lost.x", "class Lost {}\n")
            assertThat(tools.text(XTC_BUILD))
                .contains("\nNot compiled, as they declare the same module: `Broken.x`, `lib/Good.x`.\n", "`lost/Lost.x`")
            write("Broken.x", "module Broken {\n    package good import Good;\n}\n")
            write("lib/Good.x", "module Good {\n    package broken import Broken;\n}\n")
            listOf(XTC_BUILD to "{}", XTC_TEST to "{}", XTC_RUN to """{"module": "Good"}""").forEach { (tool, arguments) ->
                assertThat(tools.error(tool, arguments)).startsWith("None of the workspace's modules is compiled until this is put right: ")
            }
        }
    }

    @Test
    fun `a build that stops before it has modules says why, and one that was cancelled that it was`() {
        val roots = Roots(listOf(directory.toFile()))
        val changed = BuildDiagnostic(severity = BuildDiagnostic.ERROR, code = "CHANGED", message = "CHANGED: files changed on disk")
        val stopped = BuildResponse(cancelled = true, diagnostics = listOf(DocumentDiagnostics("urn:app", listOf(changed))))
        assertThat(buildReport(stopped, roots))
            .isEqualTo("The build did not finish.\n\n1 error:\n  urn:app:1:1 error CHANGED: files changed on disk\n")
        assertThat(buildReport(BuildResponse(cancelled = true), roots)).isEqualTo("The build was cancelled.\n")
        assertThat(buildReport(BuildResponse(succeeded = true), roots)).startsWith("Nothing was built: ")
    }

    // what a default run checks of xtc_test and xtc_run: the answers that come before a build or a process starts
    @Test
    fun `xtc_test and xtc_run refuse the arguments that they cannot take, before anything builds or starts`() {
        write("App.x", "module App {\n    void run() {}\n}\n")
        withTools { _, tools ->
            assertThat(tools.text(XTC_TEST))
                .isEqualTo("No module of the workspace has tests: xunit runs a module's methods annotated @Test.\n")
            assertThat(tools.error(XTC_TEST, """{"module": "App"}"""))
                .isEqualTo("The module `App` has no tests: xunit runs a module's methods annotated @Test.")
            write("Mathy.x", MATHY)
            assertThat(tools.error(XTC_TEST, """{"tests": ["adds"]}""")).isEqualTo("`tests` selects tests of one module: give `module`.")
            assertThat(tools.error(XTC_TEST, """{"module": "Mathy", "tests": ["nope"]}"""))
                .isEqualTo("No test of `Mathy` has the selector `nope`; its selectors: adds, fails, Inner, Inner.works.")
            assertThat(tools.error(XTC_TEST, """{"module": "Nope"}""")).startsWith("No module of the workspace is named `Nope`")

            // a module that can't be compiled is not one without tests, nor is one that imports it
            write("Mathy.x", "module Mathy {\n    @Test void adds( {}\n}\n")
            write("MathyTest.x", "module MathyTest {\n    package mathy import Mathy;\n    @Test void adds() {}\n}\n")
            assertThat(tools.text(XTC_TEST)).isEqualTo(
                "No module that compiles has tests: xunit runs a module's methods annotated @Test.\nNot run, if they have tests, as " +
                    "each does not compile or imports a module that does not: Mathy, MathyTest. $XTC_DIAGNOSTICS says why.\n",
            )
            assertThat(tools.error(XTC_TEST, """{"module": "MathyTest"}"""))
                .startsWith(
                    "The tests of `MathyTest`, if it has any, can't run.\nThe build failed: 1 of 2 modules did not compile, and 1 were not built.\n",
                ).contains("\n  Mathy.x:2:")

            assertThat(tools.error(XTC_RUN)).isEqualTo("`module` is missing")
            assertThat(tools.error(XTC_RUN, """{"action": "stop"}""")).isEqualTo("`action` acts on a run that started: give its `runId`.")
            assertThat(tools.error(XTC_RUN, """{"runId": "x", "module": "App"}"""))
                .isEqualTo("`module` goes with a new run, not with `runId`.")
            assertThat(tools.error(XTC_RUN, """{"runId": "x"}""")).startsWith("No run has the ID `x`: ")
            assertThat(tools.error(XTC_RUN, """{"module": "Nope"}""")).startsWith("No module of the workspace is named `Nope`")
        }
    }

    @Test
    @Slow
    fun `a cancelled xtc_run or xtc_debug ends its program, while it waits for it and once it has its answer`() {
        write("Spin.x", SPIN)
        // a process ends with its program, so that its end says that the program's was
        withTools(LIVELOCK_LIMITS.copy(idle = Duration.ZERO)) { workspace, tools ->
            val server = workspace.server.awaited()
            val starts = { awaitUntil("the program's process starts") { server.runWorkerPids().isNotEmpty() } }
            listOf(XTC_RUN, XTC_DEBUG).map(tools::getValue).forEach { tool ->
                workspace.endsPrograms(starts) { interrupted(tool, call("""{"module": "Spin", "wait": $MAX_WAIT}"""), it) }

                val answered = call("""{"module": "Spin", "wait": 0}""")
                assertThat(tool.call(answered).text()).startsWith("`Spin` still runs")
                workspace.endsPrograms(starts) { running ->
                    running()
                    answered.cancel()
                }
            }
        }
    }

    @Test
    @Slow
    fun `xtc_run runs a module with input, keeps one that still runs under its run ID, and stops it, as the workspace's end does`() {
        write("Shop.x", SHOP)
        write("Echo.x", ECHO)
        write("Spin.x", SPIN)
        write("Broken.x", BROKEN)
        val running =
            withTools { workspace, tools ->
                assertThat(tools.text(XTC_RUN, """{"module": "Shop", "input": "Ann\n", "wait": $MAX_WAIT}"""))
                    .matches("(?s)`Shop` ended with the exit code 0\\.\n\nOutput:\ntotal 32\\R.*")
                    .endsWith("hello Ann\n")
                assertThat(tools.text(XTC_RUN, """{"module": "Broken"}"""))
                    .startsWith("`Broken` did not run: its build failed.\nThe build failed: 1 of 1 module did not compile.\n")
                    .contains("Broken.x:3:17 error ")

                // a program that waits for input runs on under its run ID, which input and its end then reach
                val echo = runId(tools.text(XTC_RUN, """{"module": "Echo", "method": "answer", "args": ["heard"], "wait": 0}"""))
                assertThat(tools.text(XTC_RUN, """{"runId": "$echo", "action": "input", "input": "a\n", "end": true, "wait": $MAX_WAIT}"""))
                    .startsWith("`Echo` ended with the exit code 0.\n")
                    .contains("heard a\n")
                assertThat(tools.error(XTC_RUN, """{"runId": "$echo"}""")).startsWith("No run has the ID `$echo`: ")

                // a program that never ends runs on until a call stops it
                val spin = runId(tools.text(XTC_RUN, """{"module": "Spin", "wait": 0}"""))
                assertThat(tools.text(XTC_RUN, """{"runId": "$spin", "wait": 0}""")).startsWith("`Spin` still runs, as the run `$spin`.\n")
                assertThat(tools.text(XTC_STATUS)).contains("\nPrograms that still run (1):\n  Spin  $XTC_RUN with runId $spin\n")
                assertThat(tools.error(XTC_RUN, """{"runId": "$spin", "input": "x"}"""))
                    .isEqualTo("`input` and `end` go with `action` input.")
                assertThat(tools.text(XTC_RUN, """{"runId": "$spin", "action": "stop"}"""))
                    .startsWith("`Spin` was stopped, and ended with the exit code 143.\n")
                assertThat(tools.text(XTC_STATUS)).doesNotContain("still run")

                tools.text(XTC_RUN, """{"module": "Spin", "wait": 0}""")
                workspace.server.awaited().runWorkerPids()
            }
        assertThat(running).isNotEmpty()
        awaitUntil("the programs end with the workspace") { running.none { ProcessHandle.of(it).isPresent } }
    }

    private companion object {
        const val BROKEN = "module Broken {\n    void run() {\n        Int x = \"nope\";\n    }\n}\n"

        /** A program that says its first argument ahead of each line it reads, until an empty one. */
        val ECHO =
            """
            module Echo {
                void answer(String[] words) {
                    @Inject Console console;
                    while (True) {
                        String line = console.readLine();
                        if (line == "") {
                            return;
                        }
                        console.print($"{words[0]} {line}");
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
    }
}
