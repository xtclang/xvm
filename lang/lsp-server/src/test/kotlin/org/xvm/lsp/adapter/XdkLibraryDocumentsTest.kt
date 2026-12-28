package org.xvm.lsp.adapter

import com.google.gson.JsonParser
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.adapter.xdk.XdkLibrarySources
import org.xvm.lsp.protocol.ServerOptions
import org.xvm.lsp.server.TraceRecording
import org.xvm.testing.awaited
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/**
 * Checks revision-owned library source documents in virtual and file-backed views. Navigation
 * must find declarations independently of which symbols a consumer previously queried.
 */
class XdkLibraryDocumentsTest {
    @Test
    fun `matching bundled sources have revision owned content and declarations in file and virtual views`() {
        XdkAdapter().use { adapter ->
            val uri = "file:///App.x"
            val text = "module App { package xml import xml.xtclang.org; void accept(xml.Document doc) {} }"
            assertThat(adapter.compile(uri, text).diagnostics).isEmpty()
            val at = text.indexOf("Document")
            val location = requireNotNull(adapter.findDefinition(uri, 0, at))
            val document = requireNotNull(adapter.readOnlyDocument(location.uri))
            assertThat(URI(document.uri).scheme).isEqualTo("ecstasy-library")
            assertThat(URI(document.uri).authority).isEqualTo("xml.xtclang.org")
            assertThat(document.text).isEqualTo(Files.readString(Path.of(URI(location.uri))))
            assertThat(adapter.readOnlyDocument(document.uri)).isEqualTo(document)
            listOf(location.uri, document.uri).forEach { source ->
                assertThat(adapter.getHoverInfo(source, location.startLine, location.startColumn)).contains("Document")
                assertThat(adapter.compile(source, "module Forged {} ").diagnostics).isEmpty()
                assertThat(adapter.prepareRename(source, location.startLine, location.startColumn)).isNull()
                assertThat(adapter.formatDocument(source, document.text, FormattingOptions(4, true))).isEmpty()
                assertThat(adapter.readOnlyDocument(source)?.text).isEqualTo(document.text)
            }
            adapter.replaceDependencies(emptyList())
            assertThat(adapter.readOnlyDocument(document.uri)).isEqualTo(document)
            assertThat(adapter.readOnlyDocument(document.uri.replace("/xml/", "/../"))).isNull()
            assertThat(adapter.readOnlyDocument("file:///etc/passwd")).isNull()
            adapter.close()
            assertThat(adapter.readOnlyDocument(document.uri)).isNull()
        }
    }

    @Test
    fun `library view resolves declarations never previously queried by the consumer`() {
        XdkAdapter().use { adapter ->
            val text = "module App { String text = \"value\"; }"
            assertThat(adapter.compile("file:///App.x", text).diagnostics).isEmpty()
            val location = requireNotNull(adapter.findDefinition("file:///App.x", 0, text.indexOf("String")))
            val document = requireNotNull(adapter.readOnlyDocument(location.uri))
            val lines = document.text.lines()
            val line = lines.indexOfFirst { it.contains("Int size.get()") }
            assertThat(line).isNotNegative()
            val column = lines[line].indexOf("size")
            assertThat(adapter.getHoverInfo(document.uri, line, column)).contains("size")
            val consumer = "module App { Int length(String text) = text.size; }"
            assertThat(adapter.compile("file:///App.x", consumer).diagnostics).isEmpty()
            val declared = requireNotNull(adapter.findDefinition("file:///App.x", 0, consumer.indexOf("size")))
            assertThat(declared.startLine to declared.startColumn).isEqualTo(line to column)
        }
    }

    @Test
    fun `a named argument of a library method goes to its parameter in the library's source`() {
        XdkAdapter().use { adapter ->
            val text = "module App { Int[] frozen(Int[] values) = values.freeze(inPlace=True); }"
            assertThat(adapter.compile("file:///App.x", text).diagnostics).isEmpty()
            val location = requireNotNull(adapter.findDefinition("file:///App.x", 0, text.indexOf("inPlace")))
            val declared = Files.readAllLines(Path.of(URI(location.uri)))[location.startLine]
            assertThat(declared.substring(location.startColumn, location.endColumn)).isEqualTo("inPlace")
            assertThat(declared).contains("freeze(Boolean inPlace")
            // the library's source is read-only: the parameter is renamed nowhere from here
            assertThat(adapter.prepareRename("file:///App.x", 0, text.indexOf("inPlace"))).isNull()
        }
    }

    @Test
    fun `a library source's imports and type names go to their declarations in the library`() {
        // the copy that navigation or a stack frame opens, which is compiled on its own here
        val uri = copy("ecstasy/mgmt/Container.x")
        val text = Files.readString(Path.of(URI(uri)))
        val lines = text.lines()
        compilingAlone().use { adapter ->
            adapter.compile(uri, text)
            val template = "ecstasy/reflect/ModuleTemplate.x" to "ModuleTemplate"
            assertThat(adapter.target(uri, lines, "import reflect.ModuleTemplate;", "ModuleTemplate")).isEqualTo(template)
            assertThat(
                adapter.target(uri, lines, "import reflect.ModuleTemplate;", "reflect"),
            ).isEqualTo("ecstasy/reflect.x" to "reflect")
            // by the file's import
            assertThat(adapter.target(uri, lines, "collectInjections(ModuleTemplate template", "ModuleTemplate")).isEqualTo(template)
            // by an implicit import
            assertThat(adapter.target(uri, lines, "limitCompute(Duration max", "Duration"))
                .isEqualTo("ecstasy/temporal/Duration.x" to "Duration")
            assertThat(adapter.target(uri, lines, "extends Service.ServiceControl", "ServiceControl"))
                .isEqualTo("ecstasy/Service.x" to "ServiceControl")
            // a declaration's own name
            assertThat(
                adapter.target(uri, lines, "Tuple invoke(String methodName", "invoke"),
            ).isEqualTo("ecstasy/mgmt/Container.x" to "invoke")
        }
    }

    @Test
    fun `a library source's copy is compiled with its whole library, and every name in it goes to its declaration`(
        @TempDir workspace: Path,
    ) {
        Files.writeString(
            workspace.resolve("App.x"),
            "module App { class Shout implements Closeable { @Override void close(Exception? cause = Null) {} } " +
                "void shut(Closeable c) { c.close(); } String loud(String s) = same(s.toUppercase()); String same(String s) = s; Object day() = TimeOfDay.PicosPerDay; }",
        )
        val string = copy("ecstasy/text/String.x")
        val text = Files.readString(Path.of(URI(string)))
        val lines = text.lines()
        XdkAdapter().use { adapter ->
            adapter.initializeWorkspace(listOf("$workspace"))
            // the library's module file is the scope of each of its sources
            assertThat(adapter.analysisScope(string)).endsWith("/ecstasy.x")
            assertThat(adapter.analysisScope(copy("ecstasy/mgmt/Container.x"))).isEqualTo(adapter.analysisScope(string))
            assertThat(adapter.compile(string, text).diagnostics).isEmpty()
            // a call on an expression, in a method body, to a method of another file
            assertThat(adapter.target(string, lines, "buffer.add(transform(ch));", "add")).isEqualTo("ecstasy/text/StringBuffer.x" to "add")
            assertThat(adapter.target(string, lines, "buffer.add(transform(ch));", "buffer")).isEqualTo("ecstasy/text/String.x" to "buffer")
            assertThat(adapter.target(string, lines, "appendTo(buf);", "appendTo")).isEqualTo("ecstasy/text/String.x" to "appendTo")
            assertThat(adapter.target(string, lines, "StringBuffer buffer = new StringBuffer(size);", "size"))
                .isEqualTo("ecstasy/text/String.x" to "size")
            val row = lines.indexOfFirst { it.contains("buffer.add(transform(ch));") }
            assertThat(adapter.getHoverInfo(string, row, lines[row].indexOf("add"))).contains("add")

            // each name of a copy: as an editor opens the file, as the server names it, and of the content that an editor
            // shows; an editor hands back the item with its own
            fun names(uri: String) =
                Path.of(URI(uri)).let { listOf("${it.toUri()}", "${it.toFile().toURI()}", checkNotNull(adapter.readOnlyDocument(uri)).uri) }
            val declared = lines.indexOf("const String")
            for (uri in names(string)) {
                val type = adapter.prepareTypeHierarchy(uri, declared, "const ".length).single().copy(uri = uri)
                assertThat(adapter.getSupertypes(type).map { it.name }).describedAs(uri).contains("Stringable", "Destringable")
                // the calls in the library, then the workspace's
                val upper = lines.indexOfFirst { it.contains(" toUppercase()") }
                val method = adapter.prepareCallHierarchy(uri, upper, lines[upper].indexOf("toUppercase")).single().copy(uri = uri)
                assertThat(method.name).describedAs(uri).isEqualTo("toUppercase")
                val called = adapter.getOutgoingCalls(method).map { it.to }.single { it.name == "makeImmutable" }
                for (named in names(called.uri)) {
                    assertThat(
                        adapter.getIncomingCalls(called.copy(uri = named)).map { it.from.name },
                    ).describedAs(named).contains("toUppercase")
                }
                val caller = adapter.getIncomingCalls(method).last().from
                assertThat(caller.name to caller.uri.substringAfterLast('/')).describedAs(uri).isEqualTo("loud" to "App.x")
                assertThat(adapter.getOutgoingCalls(caller).map { it.to.name }).describedAs(uri).containsExactly("same")
            }
            // the library's own subtypes, then the workspace's
            val closeable = adapter.findLibrarySymbols("Closeable").first().location
            for (uri in names(closeable.uri)) {
                val type = adapter.prepareTypeHierarchy(uri, closeable.startLine, closeable.startColumn).single().copy(uri = uri)
                assertThat(adapter.getSubtypes(type).map { it.name })
                    .describedAs(uri)
                    .containsOnlyOnce("Reader", "ResourceProvider", "Shout")
                    .endsWith("Shout")
                val implementation = adapter.findImplementation(uri, closeable.startLine, closeable.startColumn).single()
                assertThat(implementation.uri).describedAs(uri).endsWith("/App.x")
                for (declaration in listOf(true, false)) {
                    val uses = adapter.findReferences(uri, closeable.startLine, closeable.startColumn, declaration)
                    val files = uses.map { it.uri.substringAfterLast('/') }
                    assertThat(files).describedAs(uri).contains("Reader.x", "Channel.x").endsWith("App.x", "App.x")
                    assertThat(files.count { it == "App.x" }).describedAs(uri).isEqualTo(2)
                    assertThat(files.count { it == "Closeable.x" }).describedAs(uri).isEqualTo(if (declaration) 1 else 0)
                }
            }
            // asked on an import in the library, which is a use too
            val zone = copy("ecstasy/temporal/TimeZone.x")
            val source = Files.readAllLines(Path.of(URI(zone)))
            val imported = source.indexOfFirst { "import TimeOfDay.PicosPerDay;" in it }
            val days = adapter.findReferences(zone, imported, source[imported].indexOf("PicosPerDay"), false)
            assertThat(
                days.map { it.uri.substringAfterLast('/') to it.startLine },
            ).contains("TimeZone.x" to imported).endsWith("App.x" to 0)
            // the server asks under its document lock, so the question must not wait for the compiler's worker, also where
            // the analysis has no name
            val busy = CountDownLatch(1)
            try {
                adapter.onCompilerWorker("busy") { busy.await() }
                val asked = CompletableFuture.supplyAsync { adapter.findReferencesAsync(zone, imported, 0, false) }.awaited()
                assertThat(asked).isNotDone()
                busy.countDown()
                assertThat(asked.awaited()).isEmpty()
            } finally {
                busy.countDown()
            }
            // while a module has errors, the library's own uses are all that is known
            Files.writeString(workspace.resolve("App.x"), "module App { Missing broken; void shut(Closeable c) {} }")
            val own = adapter.findReferences(closeable.uri, closeable.startLine, closeable.startColumn, false)
            assertThat(own.map { it.uri.substringAfterLast('/') }).contains("Reader.x").doesNotContain("App.x")
        }
        // with the setting off, each copy is compiled on its own
        compilingAlone().use { adapter -> assertThat(adapter.analysisScope(string)).endsWith("/ecstasy/text/String.x") }
    }

    @Test
    fun `a project's compile preempts a library's, which then serves each copy of the library until the last closes`() {
        val string = copy("ecstasy/text/String.x")
        val container = copy("ecstasy/mgmt/Container.x")
        val lines = text(string).lines()
        preemptible { adapter, compiles, held ->
            val first = adapter.compileAsync(string, text(string))
            held.awaited()
            // the server cancels a scope's earlier result when another of its documents opens, which leaves the compile
            val second = adapter.compileAsync(container, text(container))
            first.cancel(false)
            // a project file's compile preempts the library's, held until then, and the library compiles after it
            assertThat(adapter.compileAsync("file:///App.x", "module App {}").awaited().diagnostics).isEmpty()
            assertThat(second.awaited().diagnostics).isEmpty()
            assertThat(adapter.compileAsync(string, text(string)).awaited().diagnostics).isEmpty()
            assertThat(compiles.get()).isEqualTo(2)
            // closing one copy keeps the compile for the other, and closing the last lets it go
            adapter.closeDocument(container)
            assertThat(adapter.target(string, lines, "buffer.add(transform(ch));", "add")).isEqualTo("ecstasy/text/StringBuffer.x" to "add")
            assertThat(adapter.getCachedResult(string)).isNotNull()
            adapter.closeDocument(string)
            assertThat(adapter.getCachedResult(string)).isNull()
            assertThat(compiles.get()).isEqualTo(2)
        }
    }

    @Test
    fun `a library is compiled as a whole only with a heap that fits the compile`() {
        assertThat(XdkLibrarySources.fitsLibraries(384L shl 20)).isFalse()
        assertThat(XdkLibrarySources.fitsLibraries(512L shl 20)).isFalse()
        assertThat(XdkLibrarySources.fitsLibraries(1L shl 30)).isTrue()
        // a rename's proof over ecstasy's sources holds two compiles of the workspace
        assertThat(XdkLibrarySources.fitsProofs(1L shl 30)).isFalse()
        assertThat(XdkLibrarySources.fitsProofs(2L shl 30)).isTrue()
        // the server's tests run with 1 GB, which the whole library's case needs
        assertThat(XdkLibrarySources.fitsLibraries()).isTrue()
    }

    /** The text of the copy [uri]. */
    private fun text(uri: String): String = Files.readString(Path.of(URI(uri)))

    /**
     * Runs [body] with an adapter that counts its compiles of the ecstasy library, of which it holds the first, once
     * `held` says it has started, until a project's work preempts it: the compile queue's trace says so after it has
     * told the compile to stop, and the compiler, called then, stops at once.
     */
    private fun preemptible(body: (adapter: XdkAdapter, compiles: AtomicInteger, held: CountDownLatch) -> Unit) {
        CompilerTestSupport.configure()
        val compiles = AtomicInteger()
        val held = CountDownLatch(1)
        val preempted = CountDownLatch(1)
        TraceRecording { if (it["event"]?.asString == "preempted") preempted.countDown() }.use {
            hookedAdapter { sources ->
                if (sources.sourceFile.name == "ecstasy.x" && compiles.incrementAndGet() == 1) {
                    held.countDown()
                    preempted.awaited()
                }
            }.use { body(it, compiles, held) }
        }
    }

    /** The URI of the read-only copy of the bundled ecstasy source at [path], as navigation opens it. */
    private fun copy(path: String): String = Path.of(requireNotNull(XdkLibrarySources.file("ecstasy.xtclang.org", path))).toUri().toString()

    /**
     * The file, below the copies' folder, of the declaration that [name] on the line of [lines] that has [line] names, in
     * the copy [uri], and the name it declares.
     */
    private fun XdkAdapter.target(
        uri: String,
        lines: List<String>,
        line: String,
        name: String,
    ): Pair<String, String> {
        val row = lines.indexOfFirst { it.contains(line) }
        val location = requireNotNull(findDefinition(uri, row, lines[row].indexOf(name))) { "$name in $line" }
        val declared = Files.readAllLines(Path.of(URI(location.uri)))[location.startLine]
        return location.uri.substringAfter("xtc-library-sources-").substringAfter('/') to
            declared.substring(location.startColumn, location.endColumn)
    }

    /**
     * An adapter that compiles each library source's copy on its own, as the server's `compileLibraries` option, off, has
     * it, which a client turns off in its initialization options.
     */
    private fun compilingAlone() =
        XdkAdapter().also { it.configure(ServerOptions.read(JsonParser.parseString("""{"xtcServer": {"compileLibraries": false}}"""))) }
}
