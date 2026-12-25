package org.xvm.lsp.mcp

import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.DiagnosticSeverity
import org.eclipse.lsp4j.WorkspaceDiagnosticParams
import org.eclipse.lsp4j.WorkspaceDiagnosticReport
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.adapter.Adapter
import org.xvm.lsp.adapter.CompilerTestSupport
import org.xvm.lsp.adapter.mock.MockAdapter
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.server.XtcLanguageServer
import org.xvm.testing.awaited
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch

/**
 * The MCP mode answers its client at once, while its language server still starts in the background, and stops that
 * server once its input has ended. The language server is initialized over the mode's folders as a client that pulls
 * diagnostics, and the workspace's first diagnostics, which it pulls once it is initialized, report a folder's problems.
 * A file created, changed or deleted on disk shows in the diagnostics once a look at the disk has told the server.
 */
class StdioMcpServerTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `the MCP server answers at once, while the language server still starts, and stops it once its input ends`() {
        val adapter = HeldAdapter()
        McpClient { input, output ->
            serveMcp(listOf(directory.toFile()), Implementation(SERVER_NAME, "1"), adapter::make, input, output)
        }.use { client ->
            adapter.asked.awaited("the language server to start making its adapter")
            client.request(1, "server/discover")
            val versions = client.next()["result"].asJsonObject["supportedVersions"].asJsonArray
            assertThat(versions.map { it.asString }).containsExactly("2026-07-28")
            client.legacy(2, "initialize", """{"protocolVersion": "2025-11-25", "capabilities": {}}""")
            val info = client.next()["result"].asJsonObject["serverInfo"].asJsonObject
            assertThat(info["name"].asString).isEqualTo(SERVER_NAME)
            // the input ends while the language server still starts: its start ends, and then it stops
            client.endInput()
            adapter.release.countDown()
            assertThat(client.end()).isEmpty()
        }
        assertThat(adapter.closed.count).isZero()
    }

    @Test
    fun `the language server is initialized over the folders, and the workspace's first diagnostics report a folder's problems`() {
        CompilerTestSupport.configure()
        Files.writeString(directory.resolve("Broken.x"), broken("Broken"))
        McpWorkspace(listOf(directory.toFile())) { XdkAdapter() }.use { workspace ->
            assertThat(errors(workspace.firstDiagnostics.awaited("the workspace's first diagnostics"))).containsExactly("Broken.x")
        }
    }

    @Test
    fun `a file created, changed or deleted on disk shows in the diagnostics after the next look`() {
        CompilerTestSupport.configure()
        val good = Files.writeString(directory.resolve("Good.x"), "module Good {}\n")
        McpWorkspace(listOf(directory.toFile())) { XdkAdapter() }.use { workspace ->
            assertThat(errors(workspace.firstDiagnostics.awaited("the workspace's first diagnostics"))).isEmpty()

            fun pulled(server: CompletableFuture<XtcLanguageServer>): Set<String> =
                errors(server.thenCompose { it.workspaceDiagnostics(WorkspaceDiagnosticParams(emptyList())) }.awaited("a pull"))
            val created = Files.writeString(directory.resolve("Broken.x"), broken("Broken"))
            // a pull without a look misses it, as a client without a watcher does
            assertThat(pulled(workspace.server)).isEmpty()
            assertThat(pulled(workspace.current())).containsExactly("Broken.x")
            Files.writeString(good, broken("Good"))
            assertThat(pulled(workspace.current())).containsExactlyInAnyOrder("Broken.x", "Good.x")
            Files.delete(created)
            assertThat(pulled(workspace.current())).containsExactly("Good.x")
        }
    }

    /** An adapter whose making waits for the test to release it, and which says when it is closed. */
    private class HeldAdapter {
        val asked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closed = CountDownLatch(1)

        fun make(): Adapter {
            asked.countDown()
            release.awaited("the test to release the adapter")
            return Closing(MockAdapter())
        }

        private inner class Closing(
            private val inner: Adapter,
        ) : Adapter by inner {
            override fun close() {
                closed.countDown()
                inner.close()
            }
        }
    }

    private companion object {
        /** A module [name] with a compile error. */
        fun broken(name: String) = "module $name {\n    void run() {\n        Int n = \"text\";\n    }\n}\n"

        /** The names of the files that [report] has errors in. */
        fun errors(report: WorkspaceDiagnosticReport): Set<String> =
            report.items
                .flatMap { item ->
                    item.map({ full -> full.items.filter { it.severity == DiagnosticSeverity.Error }.map { full.uri } }, { emptyList() })
                }.mapTo(sortedSetOf()) { it.substringAfterLast('/') }
    }
}
