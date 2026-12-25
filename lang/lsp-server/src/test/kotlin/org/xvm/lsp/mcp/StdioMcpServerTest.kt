package org.xvm.lsp.mcp

import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.DiagnosticSeverity
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.adapter.Adapter
import org.xvm.lsp.adapter.CompilerTestSupport
import org.xvm.lsp.adapter.mock.MockAdapter
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.testing.awaited
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch

/**
 * The MCP mode answers its client at once, while its language server still starts in the background, and stops that
 * server once its input has ended. The language server is initialized over the mode's folders as a client that pulls
 * diagnostics, and the workspace's first diagnostics, which it pulls once it is initialized, report a folder's problems.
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
        Files.writeString(directory.resolve("Broken.x"), "module Broken {\n    void run() {\n        Int n = \"text\";\n    }\n}\n")
        McpWorkspace(listOf(directory.toFile())) { XdkAdapter() }.use { workspace ->
            val report = workspace.firstDiagnostics.awaited("the workspace's first diagnostics")
            val errors =
                report.items.flatMap { item ->
                    item.map({ full -> full.items.filter { it.severity == DiagnosticSeverity.Error }.map { full.uri } }, { emptyList() })
                }
            assertThat(errors).isNotEmpty().allSatisfy { assertThat(it).endsWith("/Broken.x") }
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
}
