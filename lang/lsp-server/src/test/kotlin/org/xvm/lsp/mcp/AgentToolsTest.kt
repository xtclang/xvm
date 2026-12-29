package org.xvm.lsp.mcp

import com.google.gson.JsonParser
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.eclipse.lsp4j.ClientCapabilities
import org.eclipse.lsp4j.CodeActionCapabilities
import org.eclipse.lsp4j.CodeActionKind
import org.eclipse.lsp4j.CodeActionKindCapabilities
import org.eclipse.lsp4j.CodeActionLiteralSupportCapabilities
import org.eclipse.lsp4j.CodeActionResolveSupportCapabilities
import org.eclipse.lsp4j.DiagnosticCapabilities
import org.eclipse.lsp4j.DidChangeTextDocumentParams
import org.eclipse.lsp4j.DidOpenTextDocumentParams
import org.eclipse.lsp4j.DidSaveTextDocumentParams
import org.eclipse.lsp4j.DocumentSymbolCapabilities
import org.eclipse.lsp4j.InitializeParams
import org.eclipse.lsp4j.InitializedParams
import org.eclipse.lsp4j.ResourceOperationKind
import org.eclipse.lsp4j.TextDocumentClientCapabilities
import org.eclipse.lsp4j.TextDocumentContentCapabilities
import org.eclipse.lsp4j.TextDocumentContentChangeEvent
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.TextDocumentItem
import org.eclipse.lsp4j.VersionedTextDocumentIdentifier
import org.eclipse.lsp4j.WorkspaceClientCapabilities
import org.eclipse.lsp4j.WorkspaceEditCapabilities
import org.eclipse.lsp4j.WorkspaceFolder
import org.eclipse.lsp4j.jsonrpc.ResponseErrorException
import org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.xvm.api.EmbeddingSupport
import org.xvm.asm.ErrorList
import org.xvm.compiler.Source
import org.xvm.lsp.adapter.CompilerTestSupport
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.adapter.xdk.XdkDependency
import org.xvm.lsp.adapter.xdk.toDependency
import org.xvm.lsp.logged
import org.xvm.lsp.protocol.AgentServerParams
import org.xvm.lsp.protocol.AgentToolParams
import org.xvm.lsp.protocol.AgentToolResult
import org.xvm.lsp.protocol.RunExitedParams
import org.xvm.lsp.protocol.RunOutputParams
import org.xvm.lsp.protocol.XtcClientProtocol
import org.xvm.lsp.server.XtcLanguageServer
import org.xvm.testing.awaited
import java.net.ConnectException
import java.net.HttpURLConnection.HTTP_OK
import java.net.HttpURLConnection.HTTP_UNAUTHORIZED
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import kotlin.time.Duration

/**
 * The MCP server's tools on an editor's language server (`xtc/agentTool`): they answer for the text that the editor has,
 * write only files whose text is on disk, and leave the editor's documents and its reports as they are.
 */
class AgentToolsTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `the tools answer for the editor's unsaved text, and write none of its files until it is saved`() {
        write("Good.x", GOOD)
        editor { editor ->
            editor.open("Good.x")
            editor.type("Good.x", GOOD.replace("42", "missing"))
            assertThat(editor.text(XTC_DIAGNOSTICS)).contains("Good.x\n", "2:20 error", "Int answer() = missing;")
            editor.type("Good.x", "\n$GOOD")
            assertThat(
                editor.text(XTC_REFERENCES, """{"symbol": "Good:answer"}"""),
            ).contains("(Good.x:3)", "5:19  Int twice() = answer() * 2;")

            val refused = editor.call(XTC_RENAME, """{"symbol": "Good:answer", "newName": "reply"}""")
            assertThat(refused.isError).isTrue()
            assertThat(refused.text).startsWith("`Good.x` has changes in the editor that are not on disk. Nothing was written")
            assertThat(read("Good.x")).isEqualTo(GOOD)

            assertThat(editor.text(XTC_STATUS)).contains("Not saved in the editor: Good.x.")

            // saved, it is written, and the document stays the editor's, which reads the file again and types on
            write("Good.x", "\n$GOOD")
            assertThat(editor.text(XTC_RENAME, """{"symbol": "Good:answer", "newName": "reply"}""")).startsWith("Renamed `Good:answer`")
            assertThat(read("Good.x")).isEqualTo("\n$GOOD".replace("answer", "reply"))
            editor.type("Good.x", read("Good.x"))
            assertThat(editor.text(XTC_STATUS)).doesNotContain("Not saved")
            editor.type("Good.x", GOOD.replace("answer", "again"))
            assertThat(editor.text(XTC_REFERENCES, """{"symbol": "Good:again"}""")).contains("(Good.x:2)")
        }
    }

    @Test
    fun `a library's attached source is a file that an agent can read, also in an editor that shows it by itself`(
        @TempDir sources: Path,
    ) {
        CompilerTestSupport.configure()
        write("Good.x", GOOD)
        val text = "module Shelving {\n    /** Shelves it. */\n    static Int toShelf(Int n) {\n        return n;\n    }\n}\n"
        Files.writeString(sources.resolve("Shelving.x"), text)
        val errors = ErrorList()
        val compiled = EmbeddingSupport.instance().compileModule(Source(text, "Shelving.x"), null, errors)
        assertThat(compiled.succeeded()).describedAs(errors.errors.toString()).isTrue()
        val adapter = XdkAdapter()
        adapter.replaceDependencies(listOf(XdkDependency.fromBinary(compiled.toDependency().bytes()).withSources(listOf(sources.toFile()))))
        editor(adapter) { editor ->
            val found = editor.text(XTC_SEARCH, """{"query": "toShelf"}""")
            val path = Regex("  Shelving:toShelf  method  (.*):3\n").find(found)?.groupValues?.get(1)
            assertThat(Path.of(checkNotNull(path) { found })).hasContent(text)
            assertThat(editor.text(XTC_DESCRIBE, """{"symbol": "Shelving:toShelf"}"""))
                .contains("$path:3\n", "Shelves it.")
                .endsWith("\nSource:\n  3      static Int toShelf(Int n) {\n  4          return n;\n  5      }\n")
        }
    }

    @Test
    fun `a tool waits until the editor has read again a file that changed on disk`() {
        write("Good.x", GOOD)
        write("Closed.x", "module Closed {\n    Int one() = 1;\n}\n")
        editor { editor ->
            editor.open("Good.x")
            assertThat(editor.text(XTC_DIAGNOSTICS)).startsWith("No errors or warnings")
            // the agent's own edits: the server reads the closed file from the disk, and the open one once the editor has
            write("Closed.x", "module Closed {\n    Int two() = 2;\n}\n")
            val edited = GOOD.replace("answer", "reply")
            write("Good.x", edited)
            val answer = editor.server.agentTool(AgentToolParams(XTC_SEARCH, JsonParser.parseString("""{"query": "reply"}""").asJsonObject))
            assertThat(answer).isNotDone()
            editor.type("Good.x", edited)
            assertThat(answer.awaited().text).contains("Good:reply")
            assertThat(editor.text(XTC_SEARCH, """{"query": "Closed:two"}""")).contains("Closed.x:2")
        }
    }

    @Test
    fun `the first call sees what the agent wrote before it, and none waits for a file that the user saved and types on in`() {
        write("Good.x", GOOD)
        write("Closed.x", "module Closed {\n    Int one() = 1;\n}\n")
        editor { editor ->
            editor.open("Good.x")
            write("Closed.x", "module Closed {\n    Int two() = 2;\n}\n")
            assertThat(editor.text(XTC_SEARCH, """{"query": "Closed:two"}""")).contains("Closed.x:2")

            val saved = GOOD.replace("answer", "reply")
            editor.type("Good.x", saved)
            write("Good.x", saved)
            editor.save("Good.x")
            editor.type("Good.x", GOOD.replace("answer", "again"))
            // a workspace that waits without a limit for an editor to read a file again has nothing to wait for
            val workspace = EditorWorkspace(editor.server, reloadLimit = Duration.INFINITE)
            workspace.current().awaited()
            CompletableFuture.runAsync(workspace::awaitReload).awaited()
            assertThat(editor.text(XTC_SEARCH, """{"query": "Good:again"}""")).contains("Good.x:2")
        }
    }

    @Test
    fun `a tool waits for the editor also when the agent writes back the text that the user last saved`() {
        write("Good.x", GOOD)
        editor { editor ->
            editor.open("Good.x")
            val workspace = EditorWorkspace(editor.server, reloadLimit = Duration.INFINITE)
            workspace.current().awaited()
            val edited = GOOD.replace("answer", "reply")
            write("Good.x", edited)
            editor.type("Good.x", edited)
            write("Good.x", GOOD)
            workspace.current().awaited()
            val reloaded = CompletableFuture.runAsync(workspace::awaitReload)
            // it never ends before the editor has read the file, however long that takes
            assertThat(reloaded).failsWithin(300, TimeUnit.MILLISECONDS)
            editor.type("Good.x", GOOD)
            reloaded.awaited()
        }
    }

    @Test
    fun `a fix is written from the edit that the server leaves to the editor's resolve request`() {
        write("Imports.x", "module Imports {\n    import ecstasy.text.StringBuffer;\n\n    Int answer() = 42;\n}\n")
        editor { editor ->
            editor.open("Imports.x")
            assertThat(editor.text(XTC_FIX, """{"path": "Imports.x", "line": 2, "title": "Remove unused import 'StringBuffer'"}"""))
                .startsWith("Applied `Remove unused import 'StringBuffer'` at Imports.x:2: changed 1 file.\n")
            assertThat(read("Imports.x")).doesNotContain("import").contains("Int answer() = 42;")
        }
    }

    @Test
    fun `a program that an agent runs reports to the tool, not to the editor, an unknown tool is refused, and the log has each call`() {
        write("Hello.x", HELLO)
        val lines =
            logged {
                editor { editor ->
                    assertThat(editor.text(XTC_RUN, """{"module": "Hello"}""")).contains("Hello, agent")
                    assertThat(editor.runs).describedAs("the runs that the editor hears of").isEmpty()
                    assertThatThrownBy { editor.call("xtc_unknown", "{}") }
                        .rootCause()
                        .isInstanceOfSatisfying(ResponseErrorException::class.java) {
                            assertThat(it.responseError.code).isEqualTo(ResponseErrorCode.InvalidParams.value)
                        }
                }
            }
        assertThat(lines.filter { it.startsWith("MCP request: ") })
            .satisfiesExactly(
                { assertThat(it).startsWith("""MCP request: "tools/call $XTC_RUN" client="editor" id=1 outcome=completed in """) },
                {
                    assertThat(it)
                        .startsWith("""MCP request: "tools/call xtc_unknown" client="editor" id=2 outcome=failed in """)
                        .endsWith(": The server has no tool named xtc_unknown")
                },
            )
    }

    @Test
    fun `an agent outside the editor gets the tools over HTTP while the editor has that on, with the groups it has on then`() {
        write("Hello.x", HELLO)
        editor { editor ->
            fun serve(params: AgentServerParams) =
                editor.server
                    .agentServer(params)
                    .awaited()
                    .url
            assertThat(serve(AgentServerParams(token = " "))).isNull()

            val url = checkNotNull(serve(AgentServerParams(token = "secret")))
            assertThat(tools(url)).contains(XTC_STATUS, XTC_RUN).doesNotContain(XTC_MEMBERS)
            assertThat(serve(AgentServerParams(token = "secret", groups = listOf("explore")))).isEqualTo(url)
            assertThat(tools(url)).contains(XTC_STATUS, XTC_MEMBERS)
            assertThat(post(url, "tools/list").body()).describedAs("a list that no client keeps").contains(""""ttlMs":0""")
            assertThat(post(url, "tools/list", token = "guess").statusCode()).isEqualTo(HTTP_UNAUTHORIZED)

            // these agents too get the editor's text, which nothing saved
            editor.open("Hello.x")
            editor.type("Hello.x", HELLO.replace("Hello, agent", "Hello, unsaved"))
            val run = post(url, "tools/call", name = XTC_RUN, params = """{"arguments": {"module": "Hello"}}""").body()
            assertThat(run).contains("Hello, unsaved")

            // another token is another endpoint, and the one before ends
            val other = checkNotNull(serve(AgentServerParams(token = "other")))
            assertThat(post(other, "tools/list").statusCode()).isEqualTo(HTTP_UNAUTHORIZED)
            assertThat(post(other, "tools/list", token = "other").statusCode()).isEqualTo(HTTP_OK)

            assertThat(serve(AgentServerParams())).isNull()
            assertThatThrownBy { post(other, "tools/list", token = "other") }.isInstanceOf(ConnectException::class.java)
            // the server's end ends it too, and none starts after that
            val last = checkNotNull(serve(AgentServerParams(token = "secret")))
            editor.server.close()
            assertThatThrownBy { post(last, "tools/list") }.isInstanceOf(ConnectException::class.java)
            assertThat(serve(AgentServerParams(token = "secret"))).isNull()
        }
    }

    /** The names of the tools that the endpoint at [url] offers. */
    private fun tools(url: String): List<String> =
        JsonParser
            .parseString(post(url, "tools/list").body())
            .asJsonObject
            .getAsJsonObject("result")
            .getAsJsonArray("tools")
            .map { it.asJsonObject["name"].asString }

    /** The answer of the endpoint at [url] to a request for [method] ([httpRequest]). */
    private fun post(
        url: String,
        method: String,
        token: String = "secret",
        name: String? = null,
        params: String = "{}",
    ): HttpResponse<String> =
        HttpClient.newHttpClient().use { client ->
            client.send(httpRequest(URI(url), token, method, name, params), HttpResponse.BodyHandlers.ofString())
        }

    /** Calls [test] with an editor over [directory], whose server has looked at its files. */
    private fun editor(
        adapter: XdkAdapter = XdkAdapter(),
        test: (Editor) -> Unit,
    ) {
        CompilerTestSupport.configure()
        val runs = ConcurrentLinkedQueue<String>()
        val client =
            object : XtcClientProtocol by ToolsClient(Runs()) {
                override fun runOutput(params: RunOutputParams) {
                    runs += params.text
                }

                override fun runExited(params: RunExitedParams) {
                    runs += "exit"
                }
            }
        XtcLanguageServer(adapter).use { server ->
            server.connect(client)
            val params =
                InitializeParams().apply {
                    workspaceFolders = listOf(WorkspaceFolder(directory.toUri().toString(), "test"))
                    capabilities = CAPABILITIES
                }
            server.initialize(params).awaited()
            server.initialized(InitializedParams())
            server.discoveryIdle().awaited()
            test(Editor(server, runs))
        }
    }

    private fun write(
        path: String,
        text: String,
    ) {
        Files.writeString(directory.resolve(path), text)
    }

    private fun read(path: String): String = Files.readString(directory.resolve(path))

    /** An editor over [directory], whose documents' URIs have the authority's slashes, as VS Code and IntelliJ write them. */
    private inner class Editor(
        val server: XtcLanguageServer,
        val runs: Collection<String>,
    ) {
        private var version = 0

        fun open(path: String) =
            server.textDocumentService.didOpen(DidOpenTextDocumentParams(TextDocumentItem(uri(path), "xtc", ++version, read(path))))

        fun type(
            path: String,
            text: String,
        ) = server.textDocumentService.didChange(
            DidChangeTextDocumentParams(
                VersionedTextDocumentIdentifier(uri(path), ++version),
                listOf(TextDocumentContentChangeEvent(text)),
            ),
        )

        fun save(path: String) = server.textDocumentService.didSave(DidSaveTextDocumentParams(TextDocumentIdentifier(uri(path))))

        fun call(
            tool: String,
            arguments: String,
        ): AgentToolResult = server.agentTool(AgentToolParams(tool, JsonParser.parseString(arguments).asJsonObject)).awaited()

        fun text(
            tool: String,
            arguments: String = "{}",
        ): String = call(tool, arguments).also { assertThat(it.isError).describedAs(it.text).isFalse() }.text

        private fun uri(path: String) = "file://${directory.toRealPath().resolve(path)}"
    }

    private companion object {
        const val HELLO =
            "module Hello {\n    @Inject Console console;\n    void run() {\n        console.print(\"Hello, agent\");\n    }\n}\n"

        const val GOOD = "module Good {\n    Int answer() = 42;\n\n    Int twice() = answer() * 2;\n}\n"

        /** What an editor's client says that it can do, as far as the tools' answers depend on it. */
        val CAPABILITIES =
            ClientCapabilities().apply {
                workspace =
                    WorkspaceClientCapabilities().apply {
                        textDocumentContent = TextDocumentContentCapabilities()
                        workspaceEdit =
                            WorkspaceEditCapabilities().apply {
                                documentChanges = true
                                resourceOperations = listOf(ResourceOperationKind.Rename)
                            }
                    }
                textDocument =
                    TextDocumentClientCapabilities().apply {
                        codeAction =
                            CodeActionCapabilities().apply {
                                codeActionLiteralSupport =
                                    CodeActionLiteralSupportCapabilities(CodeActionKindCapabilities(listOf(CodeActionKind.QuickFix)))
                                dataSupport = true
                                resolveSupport = CodeActionResolveSupportCapabilities(listOf("edit"))
                            }
                        diagnostic = DiagnosticCapabilities().apply { relatedDocumentSupport = true }
                        documentSymbol = DocumentSymbolCapabilities().apply { hierarchicalDocumentSymbolSupport = true }
                    }
            }
    }
}
