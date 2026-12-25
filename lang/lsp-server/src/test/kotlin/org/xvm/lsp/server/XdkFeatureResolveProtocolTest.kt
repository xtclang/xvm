package org.xvm.lsp.server

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.eclipse.lsp4j.ClientCapabilities
import org.eclipse.lsp4j.CodeLensCapabilities
import org.eclipse.lsp4j.CodeLensParams
import org.eclipse.lsp4j.CodeLensResolveSupportCapabilities
import org.eclipse.lsp4j.ConfigurationParams
import org.eclipse.lsp4j.DidChangeTextDocumentParams
import org.eclipse.lsp4j.DidOpenTextDocumentParams
import org.eclipse.lsp4j.DocumentLinkCapabilities
import org.eclipse.lsp4j.DocumentLinkParams
import org.eclipse.lsp4j.InitializeParams
import org.eclipse.lsp4j.InlayHintCapabilities
import org.eclipse.lsp4j.InlayHintParams
import org.eclipse.lsp4j.InlayHintResolveSupportCapabilities
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.SymbolCapabilities
import org.eclipse.lsp4j.TextDocumentClientCapabilities
import org.eclipse.lsp4j.TextDocumentContentChangeEvent
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.TextDocumentItem
import org.eclipse.lsp4j.VersionedTextDocumentIdentifier
import org.eclipse.lsp4j.WorkspaceClientCapabilities
import org.eclipse.lsp4j.WorkspaceFolder
import org.eclipse.lsp4j.WorkspaceSymbolParams
import org.eclipse.lsp4j.WorkspaceSymbolResolveSupportCapabilities
import org.eclipse.lsp4j.services.LanguageClient
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.xvm.lsp.adapter.CompilerTestSupport
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.protocol.SymbolsParams
import org.xvm.testing.awaited
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicReference

/**
 * Checks lazy lenses, links, inlays and workspace symbols against document identity and negotiated fields.
 * Eager clients get complete results, stale handles expire, and disabling reference lenses preserves Run.
 */
class XdkFeatureResolveProtocolTest {
    @TempDir lateinit var root: Path
    private val source =
        """
        module Resolve {
            /** Read a number. */
            Int read(Int value) = value;
            void run() { var result = read(1); }
            // https://xtclang.org/
        }
        """.trimIndent()

    @Test
    fun `lens link hint and symbol resolve preserve identity and expire together`() {
        session(true) { server, uri ->
            val documents = server.textDocumentService
            val id = TextDocumentIdentifier(uri)
            val lens = documents.codeLens(CodeLensParams(id)).awaited().single { it.range.start.line == 0 }
            val link = documents.documentLink(DocumentLinkParams(id)).awaited().single()
            val hint =
                documents
                    .inlayHint(InlayHintParams(id, Range(Position(0, 0), Position(6, 0))))
                    .awaited()
                    .first { it.data != null }
            val symbol =
                server.workspaceService
                    .symbol(WorkspaceSymbolParams("Resolve"))
                    .awaited()
                    .right
                    .first()
            assertThat(lens.command).isNull()
            assertThat(link.target).isNull()
            assertThat(hint.tooltip).isNull()
            assertThat(symbol.location.isRight).isTrue()
            // a resolvable workspace symbol names its container, which a module itself is in none of
            assertThat(symbol.containerName).isNull()
            assertThat(
                server.workspaceService
                    .symbol(WorkspaceSymbolParams("read"))
                    .awaited()
                    .right
                    .first()
                    .containerName,
            ).isEqualTo("Resolve")
            val range = lens.range
            val label = hint.label
            assertThat(
                documents
                    .resolveCodeLens(lens)
                    .awaited()
                    .command.arguments,
            ).containsExactly(uri, "Resolve")
            assertThat(lens.range).isEqualTo(range)
            assertThat(documents.documentLinkResolve(link).awaited().target)
                .isEqualTo("https://xtclang.org/")
            assertThat(
                documents
                    .resolveInlayHint(hint)
                    .awaited()
                    .tooltip.right.value,
            ).isNotBlank()
            assertThat(hint.label).isEqualTo(label)
            assertThat(
                server.workspaceService
                    .resolveWorkspaceSymbol(symbol)
                    .awaited()
                    .location
                    .isLeft,
            ).isTrue()
            documents.didChange(
                DidChangeTextDocumentParams(
                    VersionedTextDocumentIdentifier(uri, 2),
                    listOf(TextDocumentContentChangeEvent("\n$source")),
                ),
            )
            listOf<() -> Any>(
                { documents.resolveCodeLens(lens).awaited() },
                { documents.documentLinkResolve(link).awaited() },
                { documents.resolveInlayHint(hint).awaited() },
                { server.workspaceService.resolveWorkspaceSymbol(symbol).awaited() },
            ).forEach { call ->
                assertThatThrownBy { val _ = call() }.hasMessageContaining("expired or changed")
            }
        }
    }

    @Test
    fun `clients without resolve capabilities receive complete eager results`() {
        session(false) { server, uri ->
            val documents = server.textDocumentService
            val id = TextDocumentIdentifier(uri)
            val lens = documents.codeLens(CodeLensParams(id)).awaited().single { it.range.start.line == 0 }
            assertThat(lens.command.arguments).containsExactly(uri, "Resolve")
            assertThat(lens.data).isNull()
            assertThat(
                documents
                    .documentLink(DocumentLinkParams(id))
                    .awaited()
                    .single()
                    .target,
            ).isNotBlank()
            assertThat(
                documents
                    .inlayHint(InlayHintParams(id, Range(Position(0, 0), Position(6, 0))))
                    .awaited(),
            ).anyMatch { it.tooltip != null }
            assertThat(
                server.workspaceService
                    .symbol(WorkspaceSymbolParams("Resolve"))
                    .awaited()
                    .left,
            ).allMatch { it.location.range != null }
            assertThatThrownBy { documents.resolveCodeLens(lens).awaited() }
                .hasMessageContaining("not negotiated")
        }
    }

    @Test
    fun `symbols name each declaration, and an exact query finds it by its name and by its ends`() {
        session(false) { server, uri ->
            val read =
                server
                    .symbols("read")
                    .awaited()
                    .items
                    .single { !it.library && it.name == "read" }
            assertThat(read.qualifiedName).isEqualTo("Resolve:read")
            assertThat(read.location.uri).isEqualTo(uri)
            assertThat(server.symbols("Resolve:read", exact = true).awaited().items).containsExactly(read)
            assertThat(server.symbols("rea", exact = true).awaited().items).isEmpty()
            assertThat(
                server
                    .symbols("Map.getOrDefault", exact = true)
                    .awaited()
                    .items
                    .map { it.qualifiedName to it.library },
            ).containsExactly("ecstasy:maps.Map.getOrDefault" to true)
        }
    }

    @Test
    fun `scoped reference preference changes immediately and never removes Run`() {
        val preference = AtomicReference<Any>(mapOf("references" to true))
        val requested = AtomicReference<ConfigurationParams>()
        val client = mock(LanguageClient::class.java)
        `when`(client.configuration(any())).thenAnswer { call ->
            val params = call.getArgument<ConfigurationParams>(0)
            requested.set(params)
            CompletableFuture.completedFuture(params.items.map { preference.get() })
        }
        session(false, client, true) { server, uri ->
            val params = CodeLensParams(TextDocumentIdentifier(uri))

            fun lenses() = server.textDocumentService.codeLens(params).awaited()
            val enabled = lenses()
            assertThat(enabled.map { it.command.command }).contains("xtc.runModule", "xtc.showReferences")
            val reference = enabled.single { it.range.start.line == 2 }
            assertThat(reference.command.title).isEqualTo("1 reference")
            assertThat(
                requested
                    .get()
                    .items
                    .single()
                    .scopeUri,
            ).isEqualTo(uri)
            assertThat(
                requested
                    .get()
                    .items
                    .single()
                    .section,
            ).isEqualTo("xtc.codeLens")
            preference.set(mapOf("references" to false))
            assertThat(lenses().map { it.command.command }).containsExactly("xtc.runModule")
            preference.set(mapOf("references" to "invalid"))
            assertThat(lenses().map { it.command.command }).containsExactly("xtc.runModule")
            preference.set(mapOf("references" to true))
            assertThat(lenses().map { it.command.title }).contains("1 reference")
        }
    }

    @Test
    fun `reference resolve expires after consumer edits just like Run`() {
        session(true) { server, uri ->
            val documents = server.textDocumentService
            val reference =
                documents
                    .codeLens(CodeLensParams(TextDocumentIdentifier(uri)))
                    .awaited()
                    .single { it.range.start.line == 2 }
            assertThat(reference.command).isNull()
            assertThat(
                documents
                    .resolveCodeLens(reference)
                    .awaited()
                    .command.title,
            ).isEqualTo("1 reference")
            documents.didChange(
                DidChangeTextDocumentParams(
                    VersionedTextDocumentIdentifier(uri, 2),
                    listOf(TextDocumentContentChangeEvent(source.replace("read(1)", "read(1) + read(2)"))),
                ),
            )
            assertThatThrownBy {
                documents
                    .resolveCodeLens(
                        reference,
                    ).awaited()
            }.hasMessageContaining("expired or changed")
        }
    }

    private fun session(
        lazy: Boolean,
        client: LanguageClient = mock(LanguageClient::class.java),
        configuration: Boolean = false,
        body: (XtcLanguageServer, String) -> Unit,
    ) {
        CompilerTestSupport.configure()
        val file =
            root
                .resolve("Resolve.x")
                .toFile()
                .canonicalFile
                .apply { writeText(source) }
        val uri = file.toURI().toString()
        XtcLanguageServer(XdkAdapter()).use { server ->
            server.connect(client)
            server
                .initialize(
                    InitializeParams().apply {
                        workspaceFolders =
                            listOf(WorkspaceFolder(root.toUri().toString(), "Resolve"))
                        capabilities =
                            ClientCapabilities().apply {
                                textDocument =
                                    TextDocumentClientCapabilities().apply {
                                        if (lazy) {
                                            codeLens =
                                                CodeLensCapabilities().apply {
                                                    resolveSupport =
                                                        CodeLensResolveSupportCapabilities(
                                                            listOf("command"),
                                                        )
                                                }
                                            documentLink = DocumentLinkCapabilities()
                                            inlayHint =
                                                InlayHintCapabilities().apply {
                                                    resolveSupport =
                                                        InlayHintResolveSupportCapabilities(
                                                            listOf("tooltip"),
                                                        )
                                                }
                                        }
                                    }
                                workspace =
                                    WorkspaceClientCapabilities().apply {
                                        this.configuration = configuration
                                        if (lazy) {
                                            symbol =
                                                SymbolCapabilities().apply {
                                                    resolveSupport =
                                                        WorkspaceSymbolResolveSupportCapabilities(
                                                            listOf("location.range"),
                                                        )
                                                }
                                        }
                                    }
                            }
                    },
                ).awaited()
            server.textDocumentService.didOpen(
                DidOpenTextDocumentParams(TextDocumentItem(uri, "xtc", 1, source)),
            )
            body(server, uri)
        }
    }
}
