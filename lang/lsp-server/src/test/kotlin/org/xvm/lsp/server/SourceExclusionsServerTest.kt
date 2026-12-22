package org.xvm.lsp.server

import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.ClientCapabilities
import org.eclipse.lsp4j.ConfigurationParams
import org.eclipse.lsp4j.DidChangeConfigurationParams
import org.eclipse.lsp4j.InitializeParams
import org.eclipse.lsp4j.InitializedParams
import org.eclipse.lsp4j.MessageParams
import org.eclipse.lsp4j.WorkspaceClientCapabilities
import org.eclipse.lsp4j.WorkspaceFolder
import org.eclipse.lsp4j.services.LanguageClient
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.xvm.lsp.adapter.source
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.protocol.SourceExclusions
import org.xvm.testing.awaited
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue

/**
 * What the compiler's section excludes from discovery, `exclude` and `excludedFolders`, as the server takes it: from the
 * initialization options before the first walk, and from each answer or notification of the section after, each of
 * which walks the workspace again. An invalid glob is left out; a field of the wrong type keeps the previous settings.
 */
class SourceExclusionsServerTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `the first walk leaves out what initialization excludes, and each change of the setting walks again`() {
        writeSources()
        val vendor = directory.resolve("vendor").toUri().toString()
        Session(initial = automatic(listOf("**/generated"), listOf(vendor))).use { session ->
            assertThat(session.modules()).containsExactly("App")
            session.configure(automatic(listOf("vendor/**")))
            assertThat(session.modules()).containsExactly("App", "Gen")
            // absent, the fields exclude nothing
            session.configure(mapOf("sourceModules" to null))
            assertThat(session.modules()).containsExactly("App", "Gen", "Vendored")
            // an invalid glob, and a folder that is no file URI, are left out, and the others apply
            session.configure(automatic(listOf("{unclosed", "generated"), listOf("vendor")))
            assertThat(session.modules()).containsExactly("App", "Vendored")
            assertThat(session.messages).isEmpty()
            // a field of the wrong type is an invalid configuration, which keeps the previous one with what it excluded
            session.configure(mapOf("sourceModules" to null, SourceExclusions.EXCLUDE to "generated"))
            assertThat(session.messages.single().message).contains("exclude must be an array of strings", "retained")
            assertThat(session.adapter.sourceExclusions().globs).containsExactly("generated")
            directory.source("Added", "module Added {}")
            session.adapter.refreshDiscoveredSources()
            assertThat(session.modules()).containsExactly("Added", "App", "Vendored")
        }
    }

    @Test
    fun `a client that answers the section is asked again on a change, and its new exclusions walk again`() {
        writeSources()
        Session(pull = true).use { session ->
            assertThat(session.modules()).containsExactly("App", "Gen", "Vendored")
            session.server.initialized(InitializedParams())
            requireNotNull(session.requests.awaited()).complete(listOf(automatic(listOf("generated", "vendor"))))
            assertThat(session.modules()).containsExactly("App")
            session.server.workspaceService.didChangeConfiguration(DidChangeConfigurationParams(emptyMap<String, Any>()))
            requireNotNull(session.requests.awaited()).complete(listOf(automatic(listOf("vendor/**"))))
            assertThat(session.modules()).containsExactly("App", "Gen")
        }
    }

    /** Writes `App`, `generated/Gen` and `vendor/Vendored`, each declaring the module of its name. */
    private fun writeSources() =
        listOf("App", "generated/Gen", "vendor/Vendored").forEach { path ->
            directory.source(path, "module ${path.substringAfterLast('/')} {}")
        }

    /** A compiler section that discovers the modules, excluding [globs] and [folders]. */
    private fun automatic(
        globs: List<String>,
        folders: List<String> = emptyList(),
    ) = mapOf("sourceModules" to null, SourceExclusions.EXCLUDE to globs, SourceExclusions.EXCLUDED_FOLDERS to folders)

    /** A compiler server of the directory, initialized with the compiler section [initial], that records its requests and messages. */
    private inner class Session(
        initial: Map<String, Any?>? = null,
        pull: Boolean = false,
    ) : AutoCloseable {
        val adapter = XdkAdapter()
        val server = XtcLanguageServer(adapter)
        val messages = CopyOnWriteArrayList<MessageParams>()
        val requests = LinkedBlockingQueue<CompletableFuture<List<Any>>>()

        init {
            val client = mock(LanguageClient::class.java)
            shownMessages(client, messages)
            doAnswer { call ->
                if (call
                        .getArgument<ConfigurationParams>(0)
                        .items
                        .single()
                        .section == CompilerConfiguration.SECTION
                ) {
                    CompletableFuture<List<Any>>().also(requests::add)
                } else {
                    CompletableFuture.completedFuture(listOf(emptyMap<String, Any>()))
                }
            }.`when`(client)
                .configuration(any())
            server.connect(client)
            server
                .initialize(
                    InitializeParams().apply {
                        workspaceFolders = listOf(WorkspaceFolder(directory.toUri().toString(), "test"))
                        initializationOptions = initial?.let { mapOf(CompilerConfiguration.INITIALIZATION_KEY to it) }
                        capabilities =
                            ClientCapabilities().apply {
                                textDocument = editorInitializeParams().capabilities.textDocument
                                workspace = WorkspaceClientCapabilities().apply { configuration = pull }
                            }
                    },
                ).awaited()
        }

        /** The names of the graph's modules, sorted. */
        fun modules(): List<String> = adapter.effectiveSourceModules().map { it.name }.sorted()

        fun configure(config: Any) =
            server.workspaceService.didChangeConfiguration(
                DidChangeConfigurationParams(mapOf("xtc" to mapOf("compiler" to config))),
            )

        override fun close() {
            server.shutdown().awaited()
        }
    }
}
