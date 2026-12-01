package org.xvm.lsp.server

import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.DidOpenTextDocumentParams
import org.eclipse.lsp4j.PublishDiagnosticsParams
import org.eclipse.lsp4j.TextDocumentItem
import org.eclipse.lsp4j.jsonrpc.ResponseErrorException
import org.eclipse.lsp4j.services.LanguageClient
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.xvm.lsp.Slow
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.adapter.xdk.XdkSourceModule
import org.xvm.lsp.heap.HeapRoot
import org.xvm.lsp.heap.HprofAnalyzer
import org.xvm.lsp.protocol.BuildParams
import org.xvm.lsp.protocol.HeapReportParams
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
    fun `the report lists each compiled module, whose caches keep no compile, and the file says the same`() {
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
                assertThat(caches.single { it.cache == "analysis" }.objects).describedAs(module).isPositive()
                // an analysis keeps what the features read, and neither the compile's syntax trees nor its structures and
                // constant pools, the copies of the libraries that it linked among them
                assertThat(caches.sumOf { it.pools }).describedAs(module).isZero()
                assertThat(caches.sumOf { it.structures.values.sum() }).describedAs(module).isZero()
                assertThat(caches.sumOf { it.astNodes }).describedAs(module).isZero()
            }
            // the bundled libraries come first, each a root of its own, and the core library holds its constants
            val core = report.roots.first()
            assertThat(core.folder to core.module).isEqualTo(HeapRoot.BUNDLED to "ecstasy.xtclang.org")
            assertThat(core.constants).isPositive()
            assertThat(core.structures.values.sum()).isPositive()
            assertThat(report.roots.map { it.folder }).endsWith(HeapRoot.REMAINDER)
            // the compiler's singleton refers to the bundle's repository, which the bundle's root holds
            val embedding = report.roots.single { it.cache == "embedding support" }
            assertThat(embedding.objects).isPositive()
            assertThat(embedding.shares.keys.map { report.roots[it].folder }).contains(HeapRoot.BUNDLED)

            val response = session.server.heapReport(null).awaited()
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
                        .heapReport(null)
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

    @Slow
    @Test
    fun `with a dump, the report adds the dump's analysis of the same roots, and the dump is deleted unless kept`() {
        val library = file("Library", LIBRARY)
        Session().use { session ->
            session.server.replaceCompilerSourceModules(listOf(XdkSourceModule("Library", library.toURI().toString())))
            session.open(library, LIBRARY)
            session.analyzed(library)

            val deleted = session.server.heapReport(HeapReportParams(dump = true)).awaited()
            val keptToo = session.server.heapReport(HeapReportParams(dump = true, keepDump = true)).awaited()
            val written = listOf(Path.of(deleted.path), Path.of(keptToo.path))
            try {
                assertThat(deleted.dump).contains("a full collection", "the dump's parse in a JVM of its own", "the dump was deleted")
                assertThat(deleted.dumpPath).isNull()
                val text = Files.readString(written.first())
                val dump = text.substringAfter("Heap report: an analysis of the language server's heap dump", "")
                assertThat(text).startsWith("Heap report: a walk of the language server's caches").contains("Heap dump heap-")
                assertThat(dump).contains("Library", "What no root reaches:", "Retained by constant pool:", "Duplicates:")

                assertThat(keptToo.dump).contains("the dump is kept at ${keptToo.dumpPath}")
                assertThat(Path.of(keptToo.dumpPath!!)).isRegularFile().hasParent(ServerLogs.directory)
                // the analysis finds the bundle's constants in the dump, and the module's analysis, which keeps no compile:
                // neither a syntax tree nor a constant pool, which the dump would show where the walk might not
                val analyzed = HprofAnalyzer.roots(Path.of(keptToo.dumpPath!!))
                val module = analyzed.roots.filter { it.module == "Library" }
                assertThat(analyzed.roots.map { it.module }).contains("ecstasy.xtclang.org", "Library")
                assertThat(analyzed.roots.first { it.module == "ecstasy.xtclang.org" }.constants).isPositive()
                assertThat(module.single { it.cache == "analysis" }.objects).isPositive()
                assertThat(module.sumOf { it.pools }).isZero()
                assertThat(module.sumOf { it.astNodes }).isZero()
                Files.delete(Path.of(keptToo.dumpPath!!))
                // nothing else is left of either dump: no dump file, and no analysis file
                assertThat(Files.list(ServerLogs.directory).use { files -> files.map { it.fileName.toString() }.toList() })
                    .noneMatch { it.endsWith(".hprof") || it.endsWith(".analysis") }
            } finally {
                written.forEach(Files::deleteIfExists)
                keptToo.dumpPath?.let { Files.deleteIfExists(Path.of(it)) }
            }
        }
    }

    @Slow
    @Test
    fun `after an embedded build, no module's cache holds its compile, which the dump would show`() {
        val library = file("Library", LIBRARY)
        val consumer = file("Consumer", CONSUMER)
        Session().use { session ->
            session.server.replaceCompilerSourceModules(
                listOf(
                    XdkSourceModule("Library", library.toURI().toString()),
                    XdkSourceModule("Consumer", consumer.toURI().toString(), setOf("Library")),
                ),
            )
            val built = session.server.build(BuildParams()).awaited()
            assertThat(built.succeeded).describedAs(built.toString()).isTrue()

            val response = session.server.heapReport(HeapReportParams(dump = true, keepDump = true)).awaited()
            try {
                // the dump's analysis follows what the walk cannot, such as the map behind a JDK collection's view
                val roots = HprofAnalyzer.roots(Path.of(response.dumpPath!!)).roots
                val modules = roots.filter { it.folder == HeapRoot.NO_FOLDER }
                assertThat(modules.filter { it.cache == "build" }.map { it.module }).containsExactly("Library", "Consumer")
                // each module's build keeps its artifact, and neither its syntax trees nor its compile's constant pools,
                // the copies of the libraries that it linked among them
                assertThat(modules.filter { it.cache == "build" }).allSatisfy { assertThat(it.byteArrays).isPositive() }
                assertThat(modules.sumOf { it.pools }).isZero()
                assertThat(modules.sumOf { it.astNodes }).isZero()
                assertThat(roots.first { it.module == "ecstasy.xtclang.org" }.pools).isPositive()
            } finally {
                Files.deleteIfExists(Path.of(response.path))
                response.dumpPath?.let { Files.deleteIfExists(Path.of(it)) }
            }
        }
    }

    @Test
    fun `a closed server refuses a heap report, and says why`() {
        val session = Session()
        session.close()
        val failure = runCatching { session.server.heapReport(null).awaited() }.exceptionOrNull()
        assertThat(failure).hasRootCauseInstanceOf(ResponseErrorException::class.java).rootCause().hasMessageContaining("shutting down")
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
