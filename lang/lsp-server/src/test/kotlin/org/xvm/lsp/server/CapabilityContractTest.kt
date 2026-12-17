package org.xvm.lsp.server

import com.google.gson.Gson
import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.ServerCapabilities
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.xvm.asm.BuildInfo
import org.xvm.lsp.adapter.Adapter
import org.xvm.lsp.adapter.AdapterCapability
import org.xvm.lsp.adapter.CompilerTestSupport
import org.xvm.lsp.adapter.mock.MockAdapter
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.adapter.xdk.XdkBuildModel
import org.xvm.lsp.run.RunWorkerProcess
import java.util.Properties

/** Every adapter flag has exactly one advertised provider; absent flags cannot leak a provider. */
class CapabilityContractTest {
    @ParameterizedTest
    @EnumSource(AdapterCapability::class)
    fun `a single adapter feature advertises only its provider`(feature: AdapterCapability) {
        val adapter =
            object : Adapter by MockAdapter() {
                override val capabilities = setOf(feature)
            }
        XtcLanguageServer(adapter).use { server ->
            val capabilities = server.initialize(editorInitializeParams()).join().capabilities
            assertThat(providers(capabilities)).containsExactly(provider(feature))
            assertThat(capabilities.experimental).isEqualTo(mapOf("xtcProtocol" to 1))
        }
    }

    @Test
    fun `an adapter without features advertises only synchronization, position encoding and the xtc protocol`() {
        val adapter =
            object : Adapter by MockAdapter() {
                override val capabilities = emptySet<AdapterCapability>()
            }
        XtcLanguageServer(adapter).use { server ->
            val capabilities = server.initialize(editorInitializeParams()).join().capabilities
            assertThat(Gson().toJsonTree(capabilities).asJsonObject.keySet())
                .containsExactlyInAnyOrder("textDocumentSync", "positionEncoding", "experimental")
            assertThat(capabilities.experimental).isEqualTo(mapOf("xtcProtocol" to 1))
        }
    }

    @Test
    fun `compiler capability inventory has no unsupported standard or experimental providers`() {
        CompilerTestSupport.configure()
        val adapter = XdkAdapter()
        XtcLanguageServer(adapter).use { server ->
            val capabilities = server.initialize(editorInitializeParams()).join().capabilities
            // This client has not negotiated versioned edits or pull diagnostics. It takes code actions as literals,
            // and runs the command of a safe delete's message on modules outside the workspace after its edit.
            assertThat(providers(capabilities))
                .containsExactlyInAnyOrderElementsOf(
                    (adapter.capabilities - AdapterCapability.RENAME).map(::provider) + "executeCommandProvider",
                )
            assertThat(capabilities.executeCommandProvider.commands).containsExactly(ClientPresentation.OUTSIDE_USES)
            assertThat(capabilities.experimental)
                .isEqualTo(mapOf("xtcProtocol" to 1, "xtcRenameProposal" to 1, "xtcFileMoveProposal" to 1))
            assertThat(capabilities.workspace.workspaceFolders.supported).isTrue()
            assertThat(capabilities.workspace.fileOperations).hasAllNullFieldsOrProperties()
            assertThat(capabilities.notebookDocumentSync).isNull()
        }
    }

    /**
     * A client without an editor checks the compiler it talks to: the `initialize` result names the server, and its version
     * carries the bundled XDK's commit, as its javatools' build information names it, as `+<commit>`, which the status and
     * health replies give on their own. It is the XDK's commit, not the server's own `lsp.commit`. A commit that is not a
     * hash, as the `unknown` of a build outside git, or none, is no commit: the version is then the server's alone, and the
     * replies give `?`. A server that is given no build reports the bundled javatools' own.
     */
    @Test
    fun `the initialize result, the status and the health check name the bundled XDK's commit`() {
        val info =
            CapabilityContractTest::class.java
                .getResourceAsStream("/lsp-version.properties")
                .use { Properties().apply { load(it) } }
        val version = info.getProperty("lsp.version")
        assertThat(version).isNotBlank()
        val hash = "0123456789abcdef0123456789abcdef01234567"
        assertThat(info.getProperty("lsp.commit")).isNotEqualTo(hash)

        assertThat(reported(XdkBuildModel.Build(hash, "master")))
            .containsExactly("Ecstasy Language Server", "$version+$hash", hash, hash)
        assertThat(reported(XdkBuildModel.Build("unknown", "detached-head")))
            .containsExactly("Ecstasy Language Server", version, "?", "?")
        assertThat(reported(XdkBuildModel.Build())).containsExactly("Ecstasy Language Server", version, "?", "?")
        assertThat(XdkBuildModel.Build("9ef548a066").knownCommit).isEqualTo("9ef548a066")

        // the tests' build, made in git, records a hash
        val bundled = BuildInfo.getGitCommit()
        assertThat(bundled).matches("[0-9a-f]{40}")
        XtcLanguageServer(MockAdapter()).use { server ->
            assertThat(server.healthCheck().join()).containsEntry("xdkCommit", bundled)
        }
    }

    /**
     * What a server with the bundled XDK [build] reports of it: the `initialize` result's server name and version, and the
     * `xdkCommit` of its status and of its health check.
     */
    private fun reported(build: XdkBuildModel.Build): List<Any?> =
        XtcLanguageServer(MockAdapter(), workerLimits = RunWorkerProcess.Limits(), xdkBuild = build).use { server ->
            val info = server.initialize(editorInitializeParams()).join().serverInfo
            listOf(
                info.name,
                info.version,
                server.languageServiceStatus().join()["xdkCommit"],
                server.healthCheck().join()["xdkCommit"],
            )
        }

    private fun providers(capabilities: ServerCapabilities) =
        Gson()
            .toJsonTree(capabilities)
            .asJsonObject
            .keySet()
            .filter { it.endsWith("Provider") }

    private fun provider(feature: AdapterCapability): String =
        when (feature) {
            AdapterCapability.HOVER -> "hoverProvider"
            AdapterCapability.COMPLETION -> "completionProvider"
            AdapterCapability.INLINE_COMPLETION -> "inlineCompletionProvider"
            AdapterCapability.DEFINITION -> "definitionProvider"
            AdapterCapability.DECLARATION -> "declarationProvider"
            AdapterCapability.REFERENCES -> "referencesProvider"
            AdapterCapability.DOCUMENT_SYMBOL -> "documentSymbolProvider"
            AdapterCapability.DOCUMENT_HIGHLIGHT -> "documentHighlightProvider"
            AdapterCapability.SELECTION_RANGE -> "selectionRangeProvider"
            AdapterCapability.FOLDING_RANGE -> "foldingRangeProvider"
            AdapterCapability.RENAME -> "renameProvider"
            AdapterCapability.CODE_ACTION -> "codeActionProvider"
            AdapterCapability.FORMATTING -> "documentFormattingProvider"
            AdapterCapability.RANGE_FORMATTING -> "documentRangeFormattingProvider"
            AdapterCapability.ON_TYPE_FORMATTING -> "documentOnTypeFormattingProvider"
            AdapterCapability.DOCUMENT_LINK -> "documentLinkProvider"
            AdapterCapability.SIGNATURE_HELP -> "signatureHelpProvider"
            AdapterCapability.SEMANTIC_TOKENS -> "semanticTokensProvider"
            AdapterCapability.WORKSPACE_SYMBOL -> "workspaceSymbolProvider"
            AdapterCapability.CODE_LENS -> "codeLensProvider"
            AdapterCapability.LINKED_EDITING -> "linkedEditingRangeProvider"
            AdapterCapability.TYPE_HIERARCHY -> "typeHierarchyProvider"
            AdapterCapability.TYPE_DEFINITION -> "typeDefinitionProvider"
            AdapterCapability.IMPLEMENTATION -> "implementationProvider"
            AdapterCapability.CALL_HIERARCHY -> "callHierarchyProvider"
            AdapterCapability.INLAY_HINT -> "inlayHintProvider"
            AdapterCapability.INLINE_VALUE -> "inlineValueProvider"
        }
}
