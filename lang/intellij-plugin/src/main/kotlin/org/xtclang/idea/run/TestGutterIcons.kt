package org.xtclang.idea.run

import com.intellij.execution.Executor
import com.intellij.execution.executors.DefaultDebugExecutor
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.impl.DocumentMarkupModel
import com.intellij.openapi.editor.markup.GutterIconRenderer
import com.intellij.openapi.editor.markup.HighlighterLayer
import com.intellij.openapi.editor.markup.RangeHighlighter
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.awt.RelativePoint
import com.intellij.util.concurrency.AppExecutorUtil
import com.redhat.devtools.lsp4ij.LSPIJUtils
import org.xtclang.idea.XtcFileType
import org.xvm.lsp.protocol.ModuleTests
import org.xvm.lsp.protocol.ServerTest
import java.awt.event.MouseEvent
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletionException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import javax.swing.Icon

/**
 * Run and Debug icons in the gutter of Ecstasy files, on the lines of their xunit tests and of the modules, packages
 * and classes that hold tests, from the tests the language server lists (`xtc/tests`). Ecstasy files have no PSI for
 * a line marker, so the icons are document line highlighters, as [RunGutterIcons]' are. As Java's, an icon is green
 * once its test passed, and red once it failed; a container's is of all its tests ([XtcTestStateIcon]).
 */
internal object TestGutterIcons {
    private val placed = Key.create<Placed>("xtc.testGutterIcons")

    /** The icons of a file as they were last placed: what each shows, and its highlighter. */
    private class Placed(
        val declared: List<Declared>,
        val highlighters: List<RangeHighlighter>,
    )

    /**
     * Where the results are written and read, as they are on the disk, and the icons made from them: one task at a time,
     * so that what is read last is shown last.
     */
    val background: ScheduledExecutorService = AppExecutorUtil.createBoundedScheduledExecutorService("Ecstasy test results", 1)

    /** The projects whose icons are about to show the latest results. */
    private val asked = ConcurrentHashMap.newKeySet<Project>()

    /** How long the ends of tests are gathered before the icons show them, all at once. */
    private const val GATHER_MILLIS = 100L

    /** Marks the lines of [file]'s tests, and clears marks whose test is gone. */
    fun refresh(
        project: Project,
        file: VirtualFile,
    ) = refresh(project, listOf(file))

    /** Marks the lines of each of [files]' tests, and clears marks whose test is gone, from one listing of the tests. */
    fun refresh(
        project: Project,
        files: List<VirtualFile>,
    ) {
        val marked = marked(files)
        if (project.isDisposed || marked.isEmpty()) return
        XtcTestCatalog
            .refresh(project)
            .thenRunAsync({ mark(project, marked, listed = true) }, background)
            .whenComplete { _, failure ->
                val cause = (failure as? CompletionException)?.cause ?: failure
                if (cause != null && cause !is CancellationException && !project.isDisposed) {
                    logger<TestGutterIcons>().warn("Could not show the test icons of ${marked.map { it.name }}", cause)
                }
            }
    }

    /** Shows the tests' latest results on the icons of the open files, soon, with the tests as they were last listed. */
    fun showResults(project: Project) {
        if (!asked.add(project)) return
        background.schedule({
            asked.remove(project)
            if (!project.isDisposed) mark(project, marked(FileEditorManager.getInstance(project).openFiles.toList()), listed = false)
        }, GATHER_MILLIS, TimeUnit.MILLISECONDS)
    }

    private fun marked(files: List<VirtualFile>) = files.filter { it.fileType == XtcFileType && it.isInLocalFileSystem }

    /** Marks [files] from the latest listing and results; [listed] says that the listing is new, and not only the results. */
    private fun mark(
        project: Project,
        files: List<VirtualFile>,
        listed: Boolean,
    ) {
        if (project.isDisposed) return
        val declared = declared(project, files)
        ApplicationManager.getApplication().invokeLater({
            files.forEach { file ->
                FileDocumentManager.getInstance().getCachedDocument(file)?.let { show(project, it, declared[file].orEmpty(), listed) }
            }
        }, project.disposed)
    }

    /** A test or container of tests that [module] declares in the file being marked, with the [icon] of its latest result. */
    internal data class Declared(
        val module: ModuleTests,
        val test: ServerTest,
        val line: Int,
        val icon: Icon,
    ) {
        /** Whether [other] is the same test in the same place, whatever its result. */
        fun isAt(other: Declared): Boolean = copy(icon = other.icon) == other
    }

    /** The listed tests and containers whose declarations are in [files], by file, each on its zero-based line. */
    private fun declared(
        project: Project,
        files: List<VirtualFile>,
    ): Map<VirtualFile, List<Declared>> {
        val found = HashMap<String, List<VirtualFile>>()

        // none for a file that is not marked, which is looked for once, too
        fun file(test: ServerTest): VirtualFile? =
            test.location
                ?.let { at -> found.getOrPut(at.uri) { listOfNotNull(LSPIJUtils.findResourceFor(at.uri)?.takeIf { it in files }) } }
                ?.firstOrNull()

        fun isIn(test: ServerTest): Boolean = file(test) != null || test.children.any(::isIn)
        return XtcTestCatalog
            .listed(project)
            .filter { isIn(it.tests) }
            .flatMap { module ->
                XtcTestStateIcon.of(project, module.module, module.tests).mapNotNull { (test, icon) ->
                    file(test)?.let { it to Declared(module, test, test.location!!.startLine, icon) }
                }
            }.groupBy({ (file, _) -> file }, { (_, declared) -> declared })
    }

    private fun show(
        project: Project,
        document: Document,
        declared: List<Declared>,
        listed: Boolean,
    ) {
        // in the project's own markup model, as RunGutterIcons' are
        val markup = DocumentMarkupModel.forDocument(document, project, true)
        val shown = declared.filter { it.line < document.lineCount }
        val before = markup.getUserData(placed)
        // new results change the icons where they are, as an edit since the listing has moved them with their tests
        val stay =
            before != null && before.declared.size == shown.size && before.declared.zip(shown).all { (was, test) -> was.isAt(test) } &&
                (!listed || before.isAsPlaced(document))
        if (stay && before.declared == shown) return
        val highlighters =
            if (stay) {
                before.highlighters
            } else {
                before?.highlighters?.filter { it.isValid }?.forEach(markup::removeHighlighter)
                shown.map { markup.addLineHighlighter(it.line, HighlighterLayer.ADDITIONAL_SYNTAX, null) }
            }
        shown.zip(highlighters).filter { (_, highlighter) -> highlighter.isValid }.forEach { (test, highlighter) ->
            val icon = TestIcon(project, test)
            if (highlighter.gutterIconRenderer != icon) highlighter.gutterIconRenderer = icon
        }
        markup.putUserData(placed, Placed(shown, highlighters))
    }

    /** Whether each icon is still on its test's line, which an edit can move or delete. */
    private fun Placed.isAsPlaced(document: Document): Boolean =
        declared.zip(highlighters).all { (test, it) -> it.isValid && document.getLineNumber(it.startOffset) == test.line }

    /** Runs or debugs a test, or the tests a container holds, from a popup with both. */
    private class TestIcon(
        private val project: Project,
        private val declared: Declared,
    ) : GutterIconRenderer() {
        private val name = XtcTestRuns.name(declared.module.module, declared.test)

        override fun getIcon(): Icon = declared.icon

        override fun getTooltipText(): String = name

        override fun isNavigateAction(): Boolean = true

        override fun getClickAction(): AnAction =
            object : DumbAwareAction() {
                override fun actionPerformed(event: AnActionEvent) {
                    val popup =
                        JBPopupFactory
                            .getInstance()
                            .createActionGroupPopup(
                                null,
                                popupMenuActions,
                                event.dataContext,
                                JBPopupFactory.ActionSelectionAid.MNEMONICS,
                                true,
                            )
                    (event.inputEvent as? MouseEvent)?.let { popup.show(RelativePoint(it)) }
                        ?: popup.showInBestPositionFor(event.dataContext)
                }
            }

        override fun getPopupMenuActions(): ActionGroup =
            DefaultActionGroup(
                action("Run '$name'", AllIcons.Actions.Execute, DefaultRunExecutor.getRunExecutorInstance()),
                action("Debug '$name'", AllIcons.Actions.StartDebugger, DefaultDebugExecutor.getDebugExecutorInstance()),
            )

        private fun action(
            text: String,
            icon: Icon,
            executor: Executor,
        ) = object : DumbAwareAction(text, null, icon) {
            override fun actionPerformed(event: AnActionEvent) =
                XtcTestRuns.start(project, declared.module.module, declared.module.uri, declared.test, executor)
        }

        override fun equals(other: Any?): Boolean = other is TestIcon && other.declared == declared

        override fun hashCode(): Int = declared.hashCode()
    }
}
