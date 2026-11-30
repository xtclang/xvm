package org.xvm.lsp.server

import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.DidOpenTextDocumentParams
import org.eclipse.lsp4j.PublishDiagnosticsParams
import org.eclipse.lsp4j.TextDocumentItem
import org.eclipse.lsp4j.services.LanguageClient
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.adapter.xdk.XdkSourceModule
import org.xvm.lsp.heap.HeapRoot
import org.xvm.lsp.util.ServerLogs
import org.xvm.testing.awaitAsserted
import org.xvm.testing.awaited
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList

/**
 * `xtc/heapReport` over a server that compiled fixture modules: the report lists each module, by its caches, with what
 * the walk counted of it. Only counts and the report's structure are checked, never sizes, which are estimates that
 * depend on the JVM, and nothing waits for a collection.
 */
class HeapReportServerTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `the report lists each compiled module with its constants and structures, and the file says the same`() {
        val library = file("Library", LIBRARY)
        val consumer = file("Consumer", CONSUMER)
        Session().use { session ->
            session.server.replaceCompilerSourceModules(
                listOf(
                    XdkSourceModule("Library", library.toURI().toString()),
                    XdkSourceModule("Consumer", consumer.toURI().toString(), setOf("Library")),
                ),
            )
            session.open(library, LIBRARY)
            session.open(consumer, CONSUMER)
            session.analyzed(library)
            session.analyzed(consumer)

            val report =
                session.server.heapReports
                    .walk()
                    .awaited()
            val modules = report.roots.filter { it.folder == HeapRoot.NO_FOLDER }.groupBy { it.module }
            assertThat(modules.keys).containsExactly("Library", "Consumer")
            modules.forEach { (module, caches) ->
                assertThat(caches.map { it.cache }).describedAs(module).contains("analysis", "compiles")
                assertThat(caches.sumOf { it.constants }).describedAs(module).isPositive()
                assertThat(caches.sumOf { it.structures.values.sum() }).describedAs(module).isPositive()
                assertThat(caches.sumOf { it.astTrees }).describedAs(module).isPositive()
            }
            // the bundled libraries come first, each a root of its own, and the core library holds its constants
            val core = report.roots.first()
            assertThat(core.folder to core.module).isEqualTo(HeapRoot.BUNDLED to "ecstasy.xtclang.org")
            assertThat(core.constants).isPositive()
            assertThat(report.roots.map { it.folder }).endsWith(HeapRoot.REMAINDER)

            val response = session.server.heapReport().awaited()
            val written = Path.of(response.path)
            try {
                assertThat(written.parent).isEqualTo(ServerLogs.directory)
                assertThat(written.fileName.toString()).startsWith("heap-report-").endsWith(".txt")
                assertThat(Files.readString(written)).contains("Library", "Consumer", "analysis", "Totals: ${response.summary}")
            } finally {
                Files.deleteIfExists(written)
            }
        }
    }

    @Test
    fun `an empty workspace gives a report without modules, which still renders and is written`() {
        Session().use { session ->
            val report =
                session.server.heapReports
                    .walk()
                    .awaited()
            val pseudo = setOf(HeapRoot.BUNDLED, HeapRoot.BINARIES, HeapRoot.ADAPTER, HeapRoot.DOCUMENTS, HeapRoot.REMAINDER)
            assertThat(report.roots.map { it.folder }.filterNot(pseudo::contains)).isEmpty()
            assertThat(report.roots.filter { it.folder == HeapRoot.DOCUMENTS }.sumOf { it.sources + it.astNodes }).isZero()
            assertThat(report.text()).startsWith(report.title).contains("Totals: ").doesNotContain("analysis")

            val written =
                Path.of(
                    session.server
                        .heapReport()
                        .awaited()
                        .path,
                )
            try {
                assertThat(Files.readString(written)).startsWith(report.title)
            } finally {
                Files.deleteIfExists(written)
            }
        }
    }

    private fun file(
        name: String,
        text: String,
    ): File =
        directory
            .toRealPath()
            .resolve("$name.x")
            .toFile()
            .also { it.writeText(text) }

    /** A real compiler server whose client records the published diagnostics. */
    private class Session : AutoCloseable {
        val server = XtcLanguageServer(XdkAdapter())
        val published = CopyOnWriteArrayList<PublishDiagnosticsParams>()

        init {
            val client = mock(LanguageClient::class.java)
            doAnswer { call ->
                published.add(call.getArgument(0))
                null
            }.`when`(client)
                .publishDiagnostics(any())
            server.connect(client)
            server.initialize(editorInitializeParams()).awaited()
        }

        fun open(
            file: File,
            text: String,
        ) = server.textDocumentService.didOpen(DidOpenTextDocumentParams(TextDocumentItem(file.toURI().toString(), "xtc", 1, text)))

        /** Waits for the diagnostics of [file]'s analysis, which are none, as its module compiles. */
        fun analyzed(file: File) =
            awaitAsserted {
                val last = published.lastOrNull { it.uri == file.toURI().toString() && it.version == 1 }
                assertThat(last).isNotNull()
                assertThat(last!!.diagnostics).isEmpty()
            }

        override fun close() {
            server.shutdown().awaited()
        }
    }

    private companion object {
        const val LIBRARY = "module Library { static Int value() = 1; class Base { String name = \"base\"; } }"
        const val CONSUMER = "module Consumer { package lib import Library; Int run() = lib.value(); }"
    }
}
