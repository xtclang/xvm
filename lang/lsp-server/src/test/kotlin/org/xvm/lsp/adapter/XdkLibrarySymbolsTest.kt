package org.xvm.lsp.adapter

import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.WorkspaceSymbolParams
import org.eclipse.lsp4j.services.LanguageClient
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.Mockito.mock
import org.xvm.api.EmbeddingSupport
import org.xvm.asm.ErrorList
import org.xvm.compiler.Source
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.adapter.xdk.XdkDependency
import org.xvm.lsp.adapter.xdk.XdkLibrarySources
import org.xvm.lsp.adapter.xdk.XdkSourceModule
import org.xvm.lsp.adapter.xdk.matchRank
import org.xvm.lsp.adapter.xdk.toDependency
import org.xvm.lsp.model.SymbolInfo
import org.xvm.lsp.model.SymbolInfo.SymbolKind
import org.xvm.lsp.server.XtcLanguageServer
import org.xvm.lsp.server.editorInitializeParams
import org.xvm.testing.awaited
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectory
import kotlin.io.path.writeText

/**
 * Go to Symbol in Workspace finds the libraries' declarations after the workspace's own: the bundled libraries' and the
 * attached sources' types, methods and properties, where Go to Definition opens them, at most a cap of them.
 */
class XdkLibrarySymbolsTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `a library type and a library member are found by name, each at its name in its library's source`() {
        CompilerTestSupport.configure()
        XdkAdapter().use { adapter ->
            val type = adapter.findLibrarySymbols("StringBuffer").first()
            assertThat(listOf(type.name, type.kind)).containsExactly("StringBuffer", SymbolKind.CLASS)
            assertThat(type.location.uri).endsWith("/ecstasy/text/StringBuffer.x")
            assertThat(named(type)).isEqualTo("StringBuffer")
            val member = adapter.findLibrarySymbols("getOrDefault").single()
            assertThat(listOf(member.name, member.kind)).containsExactly("getOrDefault", SymbolKind.METHOD)
            assertThat(member.location.uri).endsWith("/ecstasy/maps/Map.x")
            assertThat(named(member)).isEqualTo("getOrDefault")
            assertThat(member.containerName).isEqualTo("ecstasy:maps.Map")
            // a read-only library document, as Go to Definition's
            assertThat(adapter.readOnlyDocument(member.location.uri)).isNotNull()
        }
    }

    @Test
    fun `a query that most declarations match lists the cap of them, the closest first, and a letter lists none`() {
        CompilerTestSupport.configure()
        XdkAdapter().use { adapter ->
            val found = adapter.findLibrarySymbols("to")
            assertThat(found).hasSize(XdkLibrarySources.SYMBOL_LIMIT)
            // those named to first, then those whose names start with it, then the rest
            assertThat(found.map { matchRank(it.name, "to") }).isSorted()
            assertThat(adapter.findLibrarySymbols("t")).isEmpty()
            assertThat(adapter.findLibrarySymbols("")).isEmpty()
        }
    }

    @Test
    fun `an attached dependency's declaration is found, in its read-only snapshot, before the bundled libraries'`() {
        CompilerTestSupport.configure()
        val text = "module Shelving { static Int toShelf(Int n) = n; interface Shelf { Int load(); } }"
        val sources = Files.createDirectories(directory.resolve("sources"))
        Files.writeString(sources.resolve("Shelving.x"), text)
        val errors = ErrorList()
        val compiled = EmbeddingSupport.instance().compileModule(Source(text, "Shelving.x"), null, errors)
        assertThat(compiled.succeeded()).describedAs(errors.errors.toString()).isTrue()
        val attached = XdkDependency.fromBinary(compiled.toDependency().bytes()).withSources(listOf(sources.toFile()))
        XdkAdapter().use { adapter ->
            adapter.replaceDependencies(listOf(attached))
            val app = directory.resolve("workspace").createDirectory().resolve("App.x")
            val oak = "module App { package shelving import Shelving; class Oak implements shelving.Shelf { @Override Int load() = 1; } }"
            app.writeText(oak)
            adapter.initializeWorkspace(listOf("${app.parent}"))
            val found = adapter.findLibrarySymbols("toShelf")
            assertThat(found.map { it.name to it.kind }).containsExactly("toShelf" to SymbolKind.METHOD)
            val uri = found.single().location.uri
            assertThat(uri).isIn(attached.documents.keys)
            // in its module, which a query can name
            assertThat(found.single().containerName).isEqualTo("Shelving")
            assertThat(adapter.findLibrarySymbols("Shelving.toShelf").map { it.qualifiedName }).containsExactly("Shelving:toShelf")
            assertThat(adapter.readOnlyDocument(uri)?.text).isEqualTo(text)
            // and what the workspace has of it is found from there, wherever in its name it is asked
            val shelf = text.indexOf("Shelf {")
            val load = text.indexOf("load")
            for (asked in listOf(uri, checkNotNull(adapter.readOnlyDocument(uri)).uri)) {
                for ((at, name) in listOf(shelf to "Oak", shelf + 2 to "Oak", load to "load", load + 2 to "load")) {
                    val found = adapter.findImplementation(asked, 0, at).single()
                    assertThat(Path.of(URI(found.uri)).toRealPath()).isEqualTo(app.toRealPath())
                    assertThat(oak.substring(found.startColumn, found.endColumn)).isEqualTo(name)
                    // an attached source is not compiled: its own uses are not known, the workspace's are
                    val uses = adapter.findReferences(asked, 0, at, true).map { oak.substring(it.startColumn, it.endColumn) }
                    assertThat(uses).isEqualTo(if (name == "Oak") listOf("Shelf") else emptyList<String>())
                }
                for (at in listOf(shelf, shelf + 2)) {
                    val type = adapter.prepareTypeHierarchy(asked, 0, at).single().copy(uri = asked)
                    assertThat(type.selectionRange).isEqualTo(Range(Position(0, shelf), Position(0, shelf + "Shelf".length)))
                    assertThat(adapter.getSubtypes(type).map { it.name }).containsExactly("Oak")
                }
            }
            // the attached library's first, as the workspace's dependency, then the bundled libraries'
            assertThat(adapter.findLibrarySymbols("to").first().name).isEqualTo("toShelf")
        }
    }

    @Test
    fun `the workspace's own match is listed before a library's`() {
        CompilerTestSupport.configure()
        val app = directory.resolve("App.x").toFile().apply { writeText("module App { static Int getOrDefault(Int value) = value; }") }
        XtcLanguageServer(XdkAdapter()).use { server ->
            server.connect(mock(LanguageClient::class.java))
            server.initialize(editorInitializeParams()).awaited()
            server.replaceCompilerSourceModules(listOf(XdkSourceModule("App", app.toURI().toString())))
            val found = server.workspaceService.symbol(WorkspaceSymbolParams("getOrDefault")).awaited()
            val uris = if (found.isLeft) found.left.map { it.location.uri } else found.right.map { it.location.map({ it.uri }, { it.uri }) }
            assertThat(uris).hasSize(2)
            assertThat(Path.of(URI(uris[0])).toRealPath()).isEqualTo(app.toPath().toRealPath())
            assertThat(uris[1]).endsWith("/ecstasy/maps/Map.x")
        }
    }

    @Test
    fun `a qualified name finds the member of the type that it names, in the workspace and in the libraries`() {
        CompilerTestSupport.configure()
        val text =
            "module App {\n    class Eights {\n        void reshuffle() {}\n    }\n" +
                "    class Hand {\n        void reshuffle() {}\n    }\n}\n"
        val app = directory.resolve("App.x").toFile().apply { writeText(text) }
        val adapter = XdkAdapter()
        XtcLanguageServer(adapter).use { server ->
            server.connect(mock(LanguageClient::class.java))
            server.initialize(editorInitializeParams()).awaited()
            server.replaceCompilerSourceModules(listOf(XdkSourceModule("App", app.toURI().toString())))
            assertThat(adapter.findWorkspaceSymbols("reshuffle")).hasSize(2)
            // as Go to Symbol sends a qualified name, as typed
            val found = adapter.findWorkspaceSymbols("Eights.reshuffle").single()
            assertThat(listOf(found.name, found.location.startLine)).containsExactly("reshuffle", 2)
            assertThat(
                adapter
                    .findWorkspaceSymbols("Hand.reshuffle")
                    .single()
                    .location.startLine,
            ).isEqualTo(5)
            assertThat(adapter.findWorkspaceSymbols("Deck.reshuffle")).isEmpty()
        }
        XdkAdapter().use { libraries ->
            assertThat(
                libraries
                    .findLibrarySymbols("Map.getOrDefault")
                    .single()
                    .location.uri,
            ).endsWith("/ecstasy/maps/Map.x")
            assertThat(libraries.findLibrarySymbols("Set.getOrDefault")).isEmpty()
        }
    }

    /** The text at [symbol]'s range, in its document on disk. */
    private fun named(symbol: SymbolInfo): String {
        val location = symbol.location
        val line = Files.readAllLines(Path.of(URI(location.uri)))[location.startLine]
        return line.substring(location.startColumn, location.endColumn)
    }
}
