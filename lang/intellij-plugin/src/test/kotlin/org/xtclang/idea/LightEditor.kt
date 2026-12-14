package org.xtclang.idea

import com.intellij.diagnostic.PluginException
import com.intellij.openapi.application.AccessToken
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.testFramework.ExtensionTestUtil
import com.intellij.testFramework.LightProjectDescriptor
import com.intellij.testFramework.LoggedErrorProcessor
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import com.intellij.testFramework.fixtures.IdeaTestFixtureFactory
import com.intellij.testFramework.fixtures.impl.LightTempDirTestFixtureImpl
import com.intellij.testFramework.runInEdtAndGet
import com.intellij.testFramework.runInEdtAndWait
import com.intellij.util.ui.UIUtil
import com.redhat.devtools.lsp4ij.LanguageServerItem
import com.redhat.devtools.lsp4ij.LanguageServerWrapper
import com.redhat.devtools.lsp4ij.LanguageServiceAccessor
import com.redhat.devtools.lsp4ij.server.definition.extension.ServerExtensionPointBean
import org.jetbrains.plugins.textmate.TextMateService
import org.jetbrains.plugins.textmate.api.TextMateBundleProvider
import org.junit.jupiter.api.extension.AfterEachCallback
import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.xtclang.idea.lsp.XtcConnections
import org.xvm.testing.awaitUntil
import java.nio.file.Files
import java.nio.file.Path

/**
 * A light platform test's in-memory project, with the plugin and its dependencies loaded, for what IntelliJ does
 * in an Ecstasy file. A test registers it with `@RegisterExtension`; each test opens its own file, highlighted by
 * TextMate's Ecstasy grammar as in the IDE. The language server is [server], a stub in the test's JVM, so that
 * LSP4IJ's side runs as it does against the real one. The tests share the light project, so each test's server serves
 * that test's wrappers alone, and the wrappers that a test leaves are disposed as it ends, whether it passed or not.
 */
class LightEditor(
    val server: StubLanguageServer = StubLanguageServer(),
) : BeforeEachCallback,
    AfterEachCallback {
    /** The test's fixture; [open] gives it a file and runs on the EDT, as most tests need. */
    lateinit var fixture: CodeInsightTestFixture
        private set
    private lateinit var errors: AccessToken

    override fun beforeEach(context: ExtensionContext) {
        val factory = IdeaTestFixtureFactory.getFixtureFactory()
        val project = factory.createLightFixtureBuilder(LightProjectDescriptor.EMPTY_PROJECT_DESCRIPTOR, context.displayName).fixture
        fixture = factory.createCodeInsightFixture(project, LightTempDirTestFixtureImpl(true))
        errors = LoggedErrorProcessor.executeWith(UltimateStartup)
        runInEdtAndWait { fixture.setUp() }
        textMate.value
        ExtensionTestUtil.maskExtensions(ServerExtensionPointBean.EP_NAME, listOf(server.extension()), fixture.testRootDisposable, true)
    }

    override fun afterEach(context: ExtensionContext) {
        val project = fixture.project
        val accessor = LanguageServiceAccessor.getInstance(project)
        // the removal of this test's server, in the fixture's tearDown, disposes and forgets the wrappers it started
        val started = accessor.startedServers.toSet()
        try {
            runInEdtAndWait { fixture.tearDown() }
        } finally {
            try {
                runInEdtAndWait {
                    // the next test reuses the light project, and the wrappers that LSP4IJ keeps for it: the removal of
                    // this test's server disposes only its own, and a failed test can leave more
                    val left = accessor.startedServers.toSet()
                    accessor.projectClosing(project)
                    // TODO LSP4IJ: UP104 — projectClosing and the removal of a server dispose its wrappers with their own
                    // dispose, which leaves each registered under the project in the Disposer tree, with its client and
                    // server, until the project goes, and the light project lives as long as the JVM
                    (started + left).forEach(Disposer::dispose)
                }
            } finally {
                errors.finish()
            }
        }
    }

    /** Opens [text] as the file [name] in an editor, with the caret where [text] has `<caret>`, and runs [test] on the EDT. */
    fun <T> open(
        name: String,
        text: String,
        test: CodeInsightTestFixture.(PsiFile) -> T,
    ): T = runInEdtAndGet { fixture.test(fixture.configureByText(name, text)) }

    /** The language server connection that LSP4IJ started for the project. */
    fun connection(): LanguageServerWrapper = LanguageServiceAccessor.getInstance(fixture.project).startedServers.single()

    /** The language server that LSP4IJ started for the project, as the plugin's own code takes it. */
    fun server(): LanguageServerItem = XtcConnections.of(fixture.project).servers().single()

    /**
     * A file at [path] in [directory] on disk, with [text], which the light project's in-memory files are not, so that
     * LSP4IJ finds it by its URI.
     */
    fun file(
        directory: Path,
        path: String,
        text: String,
    ): VirtualFile {
        val file = directory.resolve(path)
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
        return checkNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(file))
    }

    /**
     * Opens [file] in the editor, has LSP4IJ connect it to the language server, and waits until the server has its text.
     */
    fun openConnected(file: VirtualFile) {
        runInEdtAndWait { fixture.openFileInEditor(file) }
        awaitConnected(file)
    }

    /** Has LSP4IJ connect [file], whether an editor shows it or not, and waits until the server has its text. */
    fun awaitConnected(file: VirtualFile) {
        connect(file)
        await("LSP4IJ opens ${file.name}") { opened(file) }
    }

    /**
     * Asks LSP4IJ to connect [file] to the server, as a request about it does, and as selecting its editor does: LSP4IJ
     * connects a file as its editor is selected only if none of its features has made the file's support yet, and one can
     * make it first, as under load a second file once never connected (ConnectDocumentToLanguageServerSetupParticipant
     * connects it as this does, which does nothing for a connected file).
     */
    fun connect(file: VirtualFile) {
        ReadAction.runBlocking<RuntimeException> {
            val psi = checkNotNull(PsiManager.getInstance(fixture.project).findFile(file))
            LanguageServiceAccessor.getInstance(fixture.project).getLanguageServers(psi, null, null)
        }
    }

    /** Whether the server has [file]'s text, from LSP4IJ's didOpen of it. */
    fun opened(file: VirtualFile): Boolean = server.texts.keys.any { it.endsWith("/${file.name}") }

    /** Waits until [condition] holds, as [what] says, dispatching the EDT's pending events between its checks. */
    fun await(
        what: String,
        condition: () -> Boolean,
    ) {
        awaitUntil(what) { condition() || false.also { runInEdtAndWait { UIUtil.dispatchAllInvocationEvents() } } }
    }

    /** The text of [file]'s document. */
    fun document(file: VirtualFile): String = runInEdtAndGet { checkNotNull(FileDocumentManager.getInstance().getDocument(file)).text }

    private companion object {
        /**
         * Registers the Ecstasy grammar with TextMate, which the plugin's own provider finds no plugin directory for here,
         * once for the test JVM, as long as its application lives. A reload builds new syntax tables of every bundle, and a
         * static cache of TextMate's highlighting (TextMateSyntaxHighlighterFactory's, of 1000 matches) keeps the tables
         * of the rules it matched: a reload for each test kept about 6 MB for each test that had highlighted a file.
         */
        val textMate: Lazy<Unit> =
            lazy {
                System.getProperty("xtc.test.textmate")?.let { bundle ->
                    TextMateBundleProvider.EP_NAME.point.registerExtension(
                        object : TextMateBundleProvider {
                            override fun getBundles() = listOf(TextMateBundleProvider.PluginBundle("Ecstasy", Path.of(bundle)))
                        },
                        ApplicationManager.getApplication(),
                    )
                    TextMateService.getInstance().reloadEnabledBundles()
                }
            }
    }

    /**
     * The IDE these tests load is IntelliJ IDEA's single distribution, whose licensed part cannot start one of its
     * startup activities in a test project and logs that as an error, which a test would otherwise fail on.
     */
    private object UltimateStartup : LoggedErrorProcessor() {
        override fun processError(
            category: String,
            message: String,
            details: Array<out String>,
            t: Throwable?,
        ): Set<Action> =
            if (generateSequence(t) { it.cause }.any { (it as? PluginException)?.pluginId?.idString == "com.intellij.modules.ultimate" }) {
                Action.NONE
            } else {
                super.processError(category, message, details, t)
            }
    }
}
