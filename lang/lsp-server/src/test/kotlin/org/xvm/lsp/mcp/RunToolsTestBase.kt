package org.xvm.lsp.mcp

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.adapter.CompilerTestSupport
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.run.LIVELOCK_LIMITS
import org.xvm.lsp.run.RunWorkerProcess
import org.xvm.testing.awaitUntil
import org.xvm.testing.awaited
import java.nio.file.Files
import java.nio.file.Path

/** What the tests of the tools that run the workspace's code share: a workspace over [directory], and the ends of its programs. */
abstract class RunToolsTestBase {
    @TempDir lateinit var directory: Path

    protected fun write(
        path: String,
        text: String,
    ) {
        val file = directory.resolve(path)
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
    }

    /** Checks that [cancel] ends the processes that run programs once [started] has returned, which it is given to call. */
    internal fun McpWorkspace.endsPrograms(
        started: () -> Unit,
        cancel: (running: () -> Unit) -> Unit,
    ) {
        val server = server.awaited()
        var workers = emptyList<Long>()
        cancel {
            started()
            workers = server.runWorkerPids()
        }
        assertThat(workers).isNotEmpty()
        awaitUntil("the program's process ends") { server.runWorkerPids().none(workers::contains) }
    }

    /** What [test] gives with a workspace over [directory] and its tools, once its first diagnostics are pulled. */
    internal fun <T> withTools(
        limits: RunWorkerProcess.Limits = LIVELOCK_LIMITS,
        test: (McpWorkspace, Map<String, McpTool>) -> T,
    ): T {
        CompilerTestSupport.configure()
        return McpWorkspace(listOf(directory.toFile().canonicalFile), limits) { XdkAdapter() }.use { workspace ->
            workspace.firstDiagnostics.awaited("the workspace's first diagnostics")
            test(workspace, tools(workspace, setOf(ToolGroup.DEBUG)))
        }
    }

    protected companion object {
        /** The module of the manual test plan's section on coding agents. */
        val SHOP: String =
            Files.readString(Path.of(System.getProperty("xtc.composite.root"), "lang/test-fixtures/coding-agents/Shop.x"))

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
    }
}
