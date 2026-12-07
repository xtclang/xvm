package org.xtclang.idea.lsp

import com.intellij.analysis.problemsView.FileProblem
import com.intellij.analysis.problemsView.HighlightingDuplicateProblem
import com.intellij.analysis.problemsView.ProblemsCollector
import com.intellij.codeInsight.daemon.impl.DaemonCodeAnalyzerImpl
import com.intellij.codeInsight.daemon.impl.MockWolfTheProblemSolver
import com.intellij.codeInsight.daemon.impl.WolfTheProblemSolverImpl
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.editor.ex.DocumentEx
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.problems.ProblemListener
import com.intellij.problems.WolfTheProblemSolver
import com.intellij.testFramework.runInEdtAndWait
import com.intellij.util.ui.UIUtil
import com.redhat.devtools.lsp4ij.LSPIJUtils
import com.redhat.devtools.lsp4ij.LanguageServerWrapper
import com.redhat.devtools.lsp4ij.features.diagnostics.LSPDiagnosticUtils
import com.redhat.devtools.lsp4ij.features.diagnostics.LSPDiagnosticsApplier
import org.assertj.core.api.Assertions.assertThat
import org.eclipse.lsp4j.Diagnostic
import org.eclipse.lsp4j.DiagnosticSeverity
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.junit.jupiter.api.io.TempDir
import org.xtclang.idea.LightEditor
import org.xtclang.idea.StubLanguageServer
import org.xvm.lsp.protocol.BuildDiagnostic
import org.xvm.lsp.protocol.BuildPosition
import org.xvm.lsp.protocol.BuildRange
import org.xvm.lsp.protocol.BuildResponse
import org.xvm.lsp.protocol.DocumentDiagnostics
import org.xvm.testing.awaited
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch

/**
 * The errors of an Ecstasy file that is not open, from the server's workspace report, make it one of IntelliJ's problem
 * files, the files the Project view marks red, and LSP4IJ keeps them as the closed document's; open files keep the
 * diagnostics LSP4IJ pulls for them. The Problems window's Project Errors lists them too, without a build, and once
 * after one. The server is the stub, which reports what each test gives it, and the client is the plugin's own;
 * IntelliJ's problem files are a real WolfTheProblemSolver's, and Project Errors its ProblemsCollector's.
 */
class ClosedFileProblemsTest {
    @JvmField
    @RegisterExtension
    val editor = LightEditor(StubLanguageServer(diagnostics = true, client = ::XtcLanguageClient))

    @TempDir
    lateinit var directory: Path

    private val server: StubLanguageServer
        get() = editor.server

    @Test
    fun `a closed file's error makes it a problem file until an edit elsewhere fixes it`() {
        val problems = problemFiles()
        val root = file("Root.x", "module Root {}\n")
        val child = file("Root/Child.x", "class Child extends Base {}\n")
        server.reported[uri(root)] = emptyList()
        server.reported[uri(child)] = listOf(error("unknown-type"))
        editor.openConnected(root)
        refresh()
        // asked for before the refresh was answered: LSP4IJ itself asks for no workspace report
        assertThat(server.requests).contains("workspace/diagnostic")
        editor.await("Child.x is a problem file") { problems.isProblemFile(child) }
        assertThat(closedCodes(child)).containsExactly("unknown-type")

        server.reported[uri(child)] = emptyList()
        refresh()
        editor.await("Child.x is no problem file") { !problems.isProblemFile(child) }
        assertThat(closedCodes(child)).isEmpty()
    }

    @Test
    fun `an open file keeps the diagnostics pulled for it`() {
        val problems = problemFiles()
        val root = file("Root.x", "module Root {}\n")
        val child = file("Root/Child.x", "class Child extends Base {}\n")
        server.pulled[uri(root)] = listOf(error("pulled"))
        server.reported[uri(root)] = listOf(error("reported"))
        server.reported[uri(child)] = listOf(error("unknown-type"))
        editor.openConnected(root)
        refresh()
        // the report has Root.x before Root/Child.x, so a publication of Root.x would have come first
        editor.await("Child.x is a problem file") { problems.isProblemFile(child) }
        editor.await("Root.x has its pulled diagnostics") { "pulled" in openCodes(root) }
        assertThat(openCodes(root)).containsExactly("pulled")
    }

    @Test
    fun `a file that opens with its error fixed is no problem file`() {
        val problems = problemFiles()
        val child = closedChildWithError()
        editor.await("Child.x is a problem file") { problems.isProblemFile(child) }

        // fixed by an edit elsewhere, and opened before a report says so: LSP4IJ drops its published error and pulls none
        server.reported[uri(child)] = emptyList()
        editor.openConnected(child)
        refresh()
        editor.await("Child.x is no problem file") { !problems.isProblemFile(child) }
        assertThat(openCodes(child)).isEmpty()
    }

    @Test
    fun `a closed file stays a problem file when LSP4IJ clears its mark last`() {
        val problems = problemFiles()
        val child = closedChildWithError()
        editor.await("Child.x is a problem file") { problems.isProblemFile(child) }

        // as a file closes, LSP4IJ clears its mark in a task of its own, which can run after the report of the errors
        // then published for it; run that clear now, after the report. LSP4IJ clears a file by reporting it from the
        // errors it holds (#1868), which announces a change of a problem file, and its disappearance had it been cleared
        val reported = CompletableFuture<String>()
        editor.fixture.project.messageBus
            .connect(editor.fixture.testRootDisposable)
            .subscribe(
                ProblemListener.TOPIC,
                object : ProblemListener {
                    override fun problemsChanged(file: VirtualFile) {
                        if (file == child) reported.complete("changed")
                    }

                    override fun problemsDisappeared(file: VirtualFile) {
                        if (file == child) reported.complete("disappeared")
                    }
                },
            )
        val features = editor.connection().clientFeatures
        LSPDiagnosticUtils.clearProblem(setOf(checkNotNull(features.getFileUri(child))), features, editor.fixture.project)
        assertThat(reported.awaited()).isEqualTo("changed")
        assertThat(problems.isProblemFile(child)).isTrue()
        assertThat(closedCodes(child)).containsExactly("unknown-type")
    }

    @Test
    fun `a file the report no longer has is no problem file`() {
        val problems = problemFiles()
        val child = closedChildWithError()
        editor.await("Child.x is a problem file") { problems.isProblemFile(child) }

        // as when its module is no longer analyzed
        server.reported.remove(uri(child))
        refresh()
        editor.await("Child.x is no problem file") { !problems.isProblemFile(child) }
        assertThat(closedCodes(child)).isEmpty()
    }

    @Test
    fun `a closed file's error is in Project Errors without a build`() {
        val child = closedChildWithError()
        editor.await("Child.x's error is in Project Errors") { projectErrors(child).isNotEmpty() }
        assertThat(projectErrors(child).map { it.text }).containsExactly("unknown-type")
        assertThat(projectErrors(child).map { it.line to it.column }).containsExactly(0 to 0)
    }

    @Test
    fun `a closed file's error is in Project Errors once after a build`() {
        val child = closedChildWithError()
        editor.await("Child.x's error is in Project Errors") { projectErrors(child).isNotEmpty() }

        // the build reports the error the report has, and lists none in a file whose report has errors
        build(child, "unknown-type")
        assertThat(projectErrors(child).map { it.text }).containsExactly("unknown-type")
        assertThat(projectErrors(child)).noneMatch { it is HighlightingDuplicateProblem }
    }

    @Test
    fun `a report of a closed file's error takes the build's place in Project Errors, and one that clears it takes it out`() {
        val problems = problemFiles()
        val child = closedChildBuilt()

        server.reported[uri(child)] = listOf(error("unknown-type"))
        refresh()
        editor.await("Child.x's error is the report's") {
            projectErrors(child).isNotEmpty() && projectErrors(child).none { it is HighlightingDuplicateProblem }
        }
        assertThat(projectErrors(child).map { it.text }).containsExactly("unknown-type")

        server.reported[uri(child)] = emptyList()
        refresh()
        editor.await("Child.x has no error in Project Errors") { projectErrors(child).isEmpty() }
        editor.await("Child.x is no problem file") { !problems.isProblemFile(child) }
    }

    @Test
    fun `an error that reaches a file's editor before LSP4IJ connects it goes with the connected document's report`() {
        val root = file("Root.x", "module Root {}\n")
        val child = file("Root/Child.x", "class Child extends Base {}\n")
        editor.openConnected(root)
        // fixed by the time LSP4IJ has connected the file, whose own pulls report none
        server.pulled[uri(child)] = emptyList()
        openMarkedBeforeConnection(child, "unknown-type")
        editor.await("Child.x's editor no longer marks the error") { "unknown-type" !in marks(child) }
    }

    @Test
    fun `an error that reaches a file's editor before LSP4IJ connects it goes with an unchanged report of the connected document`() {
        val root = file("Root.x", "module Root {}\n")
        val child = file("Root/Child.x", "class Child extends Base {}\n")
        editor.openConnected(root)
        // the error is fixed by the time LSP4IJ has connected the file; the document's report has a result ID, and a pull
        //  that names it is answered as unchanged
        server.pulled[uri(child)] = emptyList()
        server.pullResults[uri(child)] = "fixed"
        val asked = CompletableFuture<Unit>()
        val answer = CompletableFuture<Unit>()
        server.pulls = {
            if (it == uri(child) && asked.complete(Unit)) answer else CompletableFuture.completedFuture(null)
        }
        openMarkedBeforeConnection(child, "unknown-type")
        editor.await("LSP4IJ pulls Child.x") { asked.isDone }
        // the document changes for the plugin's record of reports while its first report comes, and not for LSP4IJ, which
        //  applies that report: as with an edit that LSP4IJ sends once the document is committed (X71,
        //  run-4165373714699057152), which here changes no text
        runInEdtAndWait {
            WriteAction.run<RuntimeException> {
                val document = checkNotNull(FileDocumentManager.getInstance().getDocument(child)) as DocumentEx
                document.setModificationStamp(document.modificationStamp + 1)
            }
        }
        answer.complete(Unit)
        editor.await("LSP4IJ applies Child.x's first report") { pullResultId(child) == "fixed" }
        // its next pull names that report, and the server answers it as unchanged
        refresh()
        editor.await("Child.x's editor no longer marks the error") { "unknown-type" !in marks(child) }
        assertThat(server.unchangedPulls).contains(uri(child))
    }

    /**
     * The result ID that LSP4IJ's connected document of [file] names in its next pull, from the report it applied last.
     *
     * Read at LSP4IJ's own seam, `DocumentContentSynchronizer.getPullResultId`, for a test only, as nothing else tells
     * that LSP4IJ has applied a report that changed nothing.
     */
    private fun pullResultId(file: VirtualFile): String? {
        val synchronizer =
            editor.connection().getOpenedDocument(editor.connection().clientFeatures.getFileUri(file))?.synchronizer ?: return null
        return synchronizer.javaClass
            .getDeclaredMethod("getPullResultId")
            .apply { isAccessible = true }
            .invoke(synchronizer) as String?
    }

    @Test
    fun `an error that reaches a file's editor before LSP4IJ connects it stays marked until the connected document's report`() {
        staysMarkedUntilOwnReport { }
    }

    @Test
    fun `an error that reaches a file's editor before LSP4IJ connects it stays marked through an update LSP4IJ rejects`() {
        // as a report for another version of the document, which LSP4IJ rejects, and still tells the plugin of
        staysMarkedUntilOwnReport { child ->
            val document = checkNotNull(editor.connection().getOpenedDocument(editor.connection().clientFeatures.getFileUri(child)))
            editor.connection().updateDiagnostics(child, "stub", emptyList(), checkNotNull(document.synchronizer).version + 1)
        }
    }

    @Test
    fun `an error marked before LSP4IJ connects its file is marked again by the file's own report after another document's`() {
        // as a report of the document in another document's pull, or in the workspace's, which is not its own pull's:
        // since 0.30.2 LSP4IJ marks the editor as such a report says, so the mark of an error still there is gone until
        // the document's own report brings it back (UP86)
        staysMarkedUntilOwnReport(stays = false) { child ->
            editor.connection().updateDiagnostics(child, "stub", emptyList(), null)
        }
    }

    /**
     * Gives a file the error unknown-type before LSP4IJ connects its document, as [openMarkedBeforeConnection] does, with
     * the error still there: the connected document's own pull reports it, and comes once [beforeReport] has updated
     * the file's diagnostics, as another report can. Until that report comes, the file's mark must stay, if [stays]; and
     * with it.
     */
    private fun staysMarkedUntilOwnReport(
        stays: Boolean = true,
        beforeReport: (VirtualFile) -> Unit,
    ) {
        val root = file("Root.x", "module Root {}\n")
        val child = file("Root/Child.x", "class Child extends Base {}\n")
        editor.openConnected(root)
        server.pulled[uri(child)] = listOf(error("unknown-type"))
        val asked = CompletableFuture<Unit>()
        val answer = CompletableFuture<Unit>()
        server.pulls = { if (it == uri(child)) answer.also { asked.complete(Unit) } else CompletableFuture.completedFuture(null) }
        openMarkedBeforeConnection(child, "unknown-type")
        editor.await("LSP4IJ pulls Child.x") { asked.isDone }
        val fileUri = checkNotNull(editor.connection().clientFeatures.getFileUri(child))
        val applier = LSPDiagnosticsApplier.getInstance(editor.fixture.project)
        editor.await("LSP4IJ has connected Child.x, whose report has not come") {
            editor.connection().getOpenedDocument(fileUri)?.synchronizer != null && !applier.isRefreshPending(child)
        }
        beforeReport(child)
        editor.await("LSP4IJ has nothing more to mark in Child.x's editor") { !applier.isRefreshPending(child) }
        runInEdtAndWait { UIUtil.dispatchAllInvocationEvents() }
        if (stays) assertThat(marks(child)).contains("unknown-type")

        answer.complete(Unit)
        editor.await("LSP4IJ has Child.x's report, and nothing more to mark in its editor") {
            "unknown-type" in openCodes(child) && !applier.isRefreshPending(child)
        }
        runInEdtAndWait { UIUtil.dispatchAllInvocationEvents() }
        assertThat(marks(child)).contains("unknown-type")
    }

    /**
     * Opens the editor of [file] and gives the file the error [code] before LSP4IJ connects its document; returns once the
     * editor marks it and LSP4IJ has opened the document at the server.
     */
    private fun openMarkedBeforeConnection(
        file: VirtualFile,
        code: String,
    ) {
        // LSP4IJ marks an editor's diagnostics once the daemon has its passes, which a light test's has after a first run
        runInEdtAndWait { editor.fixture.doHighlighting() }
        // the file's editor opens, and before LSP4IJ connects its document, a workspace report or a related document's
        // report gives the file an error: LSP4IJ keeps it in a document of the file without a connection, and the
        // editor marks it (UP86). The connection waits here for that, at LSP4IJ's own seam, to make certain of the order
        // that only sometimes comes otherwise
        val connecting = CountDownLatch(1)
        val marked = CountDownLatch(1)
        val connection = editor.connection()
        setBeforeRegistration {
            // this thread holds the connection's lock, which an update of diagnostics takes since 0.30.3 to list the
            // file's errors in Project Errors: an update from another thread would wait for the registration
            connection.updateDiagnostics(file, "stub", listOf(error(code)), null)
            connecting.countDown()
            marked.await()
        }
        try {
            runInEdtAndWait { editor.fixture.openFileInEditor(file) }
            // on a thread of its own, which the connection holds
            CompletableFuture.runAsync { editor.connect(file) }
            editor.await("LSP4IJ connects ${file.name}, with its error") { connecting.count == 0L }
            editor.await("${file.name}'s editor marks the error") { code in marks(file) }
        } finally {
            setBeforeRegistration(null)
            marked.countDown()
        }
        editor.await("LSP4IJ opens ${file.name}") { editor.opened(file) }
    }

    /** Runs [hook] as LSP4IJ connects a document, before it registers the document's connection; null runs nothing. */
    private fun setBeforeRegistration(hook: Runnable?) {
        LanguageServerWrapper::class.java
            .getDeclaredMethod("setBeforeRegistration", Runnable::class.java)
            .apply { isAccessible = true }
            .invoke(editor.connection(), hook)
    }

    /** The descriptions of the errors and warnings that the editor of [file] marks. */
    private fun marks(file: VirtualFile): List<String> =
        ReadAction.computeBlocking<List<String>, RuntimeException> {
            val document = checkNotNull(FileDocumentManager.getInstance().getDocument(file))
            DaemonCodeAnalyzerImpl
                .getHighlights(document, HighlightSeverity.WARNING, editor.fixture.project)
                .mapNotNull { it.description }
        }

    /** A build that reports the error [code] in [file], at the start of its first line, as [error] has it. */
    private fun build(
        file: VirtualFile,
        code: String,
    ) {
        val errors = ProjectErrors.getInstance(editor.fixture.project)
        errors.buildStarted()
        val range = BuildRange(BuildPosition(0, 0), BuildPosition(0, 5))
        errors.built(
            BuildResponse(
                diagnostics = listOf(DocumentDiagnostics(uri(file), listOf(BuildDiagnostic(range, 1, message = code, code = code)))),
            ),
        )
    }

    /** What the Problems window's Project Errors lists in [file]. */
    private fun projectErrors(file: VirtualFile): List<FileProblem> =
        ProblemsCollector.getInstance(editor.fixture.project).getFileProblems(file).filterIsInstance<FileProblem>()

    /** Opens Root.x, beside the closed Root/Child.x, which the next report has with an unknown-type error; answers Child.x. */
    private fun closedChildWithError(): VirtualFile {
        val root = file("Root.x", "module Root {}\n")
        val child = file("Root/Child.x", "class Child extends Base {}\n")
        server.reported[uri(child)] = listOf(error("unknown-type"))
        editor.openConnected(root)
        refresh()
        return child
    }

    /**
     * Opens Root.x, beside the closed Root/Child.x, which no report has, and builds with the error unknown-type in
     * Child.x, which Project Errors lists as the build's; answers Child.x.
     */
    private fun closedChildBuilt(): VirtualFile {
        val root = file("Root.x", "module Root {}\n")
        val child = file("Root/Child.x", "class Child extends Base {}\n")
        editor.openConnected(root)
        build(child, "unknown-type")
        assertThat(projectErrors(child).single()).isInstanceOf(HighlightingDuplicateProblem::class.java)
        return child
    }

    /** The project's problem files: a test application's ignores every report unless it has a real one behind it. */
    private fun problemFiles(): WolfTheProblemSolver {
        val project = editor.fixture.project
        val problems = WolfTheProblemSolver.getInstance(project)
        if (problems is MockWolfTheProblemSolver) {
            problems.setDelegate(WolfTheProblemSolverImpl.createTestInstance(project))
            Disposer.register(editor.fixture.testRootDisposable) { problems.resetDelegate() }
        }
        return problems
    }

    private fun file(
        path: String,
        text: String,
    ): VirtualFile = editor.file(directory, path, text)

    private fun uri(file: VirtualFile): String = LSPIJUtils.toUriAsString(file)

    private fun error(code: String) = Diagnostic(Range(Position(0, 0), Position(0, 5)), code, DiagnosticSeverity.Error, "stub", code)

    /** The server's refresh, as it sends one after each analysis, answered. */
    private fun refresh() {
        server.languageClient.refreshDiagnostics().awaited()
    }

    private fun closedCodes(file: VirtualFile): List<String?> =
        editor
            .connection()
            .let { it.getClosedDocument(it.clientFeatures.getFileUri(file), false) }
            ?.diagnostics
            .orEmpty()
            .map { it.code?.left }

    private fun openCodes(file: VirtualFile): List<String?> =
        editor
            .connection()
            .let { it.getOpenedDocument(it.clientFeatures.getFileUri(file)) }
            ?.diagnostics
            .orEmpty()
            .map { it.code?.left }
}
