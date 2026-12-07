package org.xvm.lsp.server

import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.ClientCapabilities
import org.eclipse.lsp4j.CodeActionCapabilities
import org.eclipse.lsp4j.CodeActionContext
import org.eclipse.lsp4j.CodeActionKindCapabilities
import org.eclipse.lsp4j.CodeActionLiteralSupportCapabilities
import org.eclipse.lsp4j.CodeActionParams
import org.eclipse.lsp4j.CodeActionTriggerKind
import org.eclipse.lsp4j.DidOpenTextDocumentParams
import org.eclipse.lsp4j.InitializeParams
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.TextDocumentClientCapabilities
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.TextDocumentItem
import org.eclipse.lsp4j.services.LanguageClient
import org.eclipse.lsp4j.services.TextDocumentService
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.xvm.lsp.adapter.Adapter
import org.xvm.lsp.adapter.CodeAction
import org.xvm.lsp.adapter.CodeAction.CodeActionKind
import org.xvm.lsp.adapter.mock.MockAdapter
import org.xvm.lsp.model.Diagnostic
import org.xvm.lsp.model.toLsp
import org.xvm.testing.awaited
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import org.xvm.lsp.adapter.Range as AdapterRange

/** A code action request's `context.only` reaches the adapter as the kinds to compute, so it computes no other. */
class CodeActionKindsTest {
    /** Records the kinds each request asks for and offers one action of each of them. */
    private class Backend(
        private val delegate: MockAdapter = MockAdapter(),
    ) : Adapter by delegate {
        val asked = CopyOnWriteArrayList<Set<CodeActionKind>>()

        override fun getCodeActionsAsync(
            uri: String,
            range: AdapterRange,
            diagnostics: List<Diagnostic>,
            kinds: Set<CodeActionKind>,
        ): CompletableFuture<List<CodeAction>> {
            asked += kinds
            return CompletableFuture.completedFuture(kinds.map { CodeAction(it.name, it) })
        }
    }

    /** One code action request: its trigger and only. */
    private data class Request(
        val trigger: CodeActionTriggerKind?,
        val only: List<String>?,
    )

    @Test
    fun `the kinds that only names, with their subkinds, are the ones the adapter computes`() {
        session { backend, documents ->
            mapOf(
                listOf("source.organizeImports") to setOf(CodeActionKind.SOURCE_ORGANIZE_IMPORTS),
                listOf("refactor") to
                    setOf(
                        CodeActionKind.REFACTOR,
                        CodeActionKind.REFACTOR_EXTRACT,
                        CodeActionKind.REFACTOR_INLINE,
                        CodeActionKind.REFACTOR_REWRITE,
                    ),
                listOf("quickfix", "source") to
                    setOf(CodeActionKind.QUICKFIX, CodeActionKind.SOURCE, CodeActionKind.SOURCE_ORGANIZE_IMPORTS),
                null to CodeActionKind.entries.toSet(),
            ).forEach { (only, expected) ->
                val titles = titles(documents, null, only)
                assertThat(backend.asked.last()).describedAs("only %s", only).isEqualTo(expected)
                assertThat(titles).describedAs("only %s", only).containsExactlyInAnyOrderElementsOf(expected.map { it.name })
            }
        }
    }

    @Test
    fun `the provider declares each kind an action can have, and no other, and answers a request for it`() {
        val server = XtcLanguageServer(Backend())
        val declared =
            try {
                server.connect(mock(LanguageClient::class.java))
                server
                    .initialize(initialization())
                    .awaited()
                    .capabilities.codeActionProvider
                    .let { if (it.isRight) it.right.codeActionKinds.orEmpty() else emptyList() }
            } finally {
                server.shutdown().awaited()
            }
        // VS Code enables Organize Imports and its key, and the editor menu's Refactor and Source Action, by these names
        assertThat(declared).contains("quickfix", "refactor", "source", "source.organizeImports")
        // the kinds an action can have are the adapter's: each is declared, and each declared is one of them
        assertThat(declared).containsExactlyInAnyOrderElementsOf(CodeActionKind.entries.map { it.toLsp() })
        session { _, documents ->
            declared.forEach { kind ->
                assertThat(request(documents, null, listOf(kind)).awaited().map { it.right.kind }).describedAs(kind).contains(kind)
            }
        }
    }

    @Test
    fun `an automatic request without only gets every kind, quick fixes included, as any other request does`() {
        val every = CodeActionKind.entries.toSet()
        mapOf(
            Request(CodeActionTriggerKind.Automatic, null) to every,
            Request(CodeActionTriggerKind.Automatic, listOf("quickfix")) to setOf(CodeActionKind.QUICKFIX),
            Request(CodeActionTriggerKind.Automatic, listOf("")) to every,
            Request(CodeActionTriggerKind.Invoked, null) to every,
            Request(null, null) to every,
        ).forEach { (request, expected) ->
            session { backend, documents ->
                val titles = titles(documents, request.trigger, request.only)
                assertThat(backend.asked.single()).describedAs("%s", request).isEqualTo(expected)
                assertThat(titles).describedAs("%s", request).containsExactlyInAnyOrderElementsOf(expected.map { it.name })
            }
        }
    }

    private fun titles(
        documents: TextDocumentService,
        trigger: CodeActionTriggerKind?,
        only: List<String>?,
    ): List<String> = request(documents, trigger, only).awaited().map { it.right.title }

    private fun request(
        documents: TextDocumentService,
        trigger: CodeActionTriggerKind?,
        only: List<String>?,
    ) = documents.codeAction(
        CodeActionParams(
            TextDocumentIdentifier(URI),
            Range(Position(0, 0), Position(0, 0)),
            CodeActionContext(emptyList()).apply {
                this.only = only
                triggerKind = trigger
            },
        ),
    )

    private fun session(body: (Backend, TextDocumentService) -> Unit) {
        val backend = Backend()
        val server = XtcLanguageServer(backend)
        try {
            server.connect(mock(LanguageClient::class.java))
            server.initialize(initialization()).awaited()
            val documents = server.textDocumentService
            documents.didOpen(DidOpenTextDocumentParams(TextDocumentItem(URI, "xtc", 1, "module Kinds {}")))
            body(backend, documents)
        } finally {
            server.shutdown().awaited()
        }
    }

    /** A client's initialization that takes code action literals of the three base kinds. */
    private fun initialization() =
        InitializeParams().apply {
            capabilities =
                ClientCapabilities().apply {
                    textDocument =
                        TextDocumentClientCapabilities().apply {
                            codeAction =
                                CodeActionCapabilities().apply {
                                    codeActionLiteralSupport =
                                        CodeActionLiteralSupportCapabilities(
                                            CodeActionKindCapabilities(listOf("quickfix", "refactor", "source")),
                                        )
                                }
                        }
                }
        }

    private companion object {
        const val URI = "file:///workspace/Kinds.x"
    }
}
