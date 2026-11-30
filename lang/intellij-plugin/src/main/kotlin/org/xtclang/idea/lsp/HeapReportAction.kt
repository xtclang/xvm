package org.xtclang.idea.lsp

import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.progress.util.ProgressIndicatorUtils
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.redhat.devtools.lsp4ij.LanguageServiceAccessor
import com.redhat.devtools.lsp4ij.ServerStatus
import org.xtclang.idea.XtcProjectAction
import org.xvm.lsp.protocol.HeapReportParams
import org.xvm.lsp.protocol.XtcServerProtocol
import java.nio.file.Path

/**
 * Asks the connected server for a heap report (`xtc/heapReport`), what its caches hold by workspace folder, module and
 * cache, and opens the plain-text file that the server writes it to, in its log directory.
 */
open class HeapReportAction : XtcProjectAction() {
    /** Whether the server also dumps its heap and analyzes the dump: a full collection, a dump and its parse. */
    protected open val dump: Boolean = false

    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        val wrapper =
            LanguageServiceAccessor.getInstance(project).startedServers.firstOrNull {
                it.serverDefinition.id == CompilerSettings.SERVER_ID && it.serverStatus == ServerStatus.started
            }
        if (wrapper == null) {
            notify(
                project,
                NotificationType.INFORMATION,
                "No Ecstasy language server runs in this project; opening an Ecstasy file starts one.",
            )
            return
        }
        val report = wrapper.initializedServer.thenCompose { (it as XtcServerProtocol).heapReport(HeapReportParams(dump = dump)) }
        if (dump) {
            // a dump takes a full collection, the dump and its parse, which can take minutes: the IDE shows that it runs
            object : Task.Backgroundable(project, DUMP_PROGRESS, false) {
                override fun run(indicator: ProgressIndicator) {
                    indicator.isIndeterminate = true
                    ProgressIndicatorUtils.awaitWithCheckCanceled(report.handle { _, _ -> null })
                }
            }.queue()
        }
        report
            // the file system's refresh is slow I/O, which the EDT must not do
            .thenApplyAsync {
                LocalFileSystem.getInstance().refreshAndFindFileByNioFile(Path.of(it.path)) to
                    listOfNotNull(it.summary, it.dump).joinToString(" ")
            }.whenComplete { opened, failure ->
                ApplicationManager.getApplication().invokeLater {
                    if (project.isDisposed) return@invokeLater
                    val file = opened?.first
                    if (file != null) {
                        FileEditorManager.getInstance(project).openFile(file, true)
                        notify(project, NotificationType.INFORMATION, opened.second)
                    } else {
                        // the server's reason, which a refused request carries in the exception that the future's wraps
                        val reason = failure?.let { it.cause ?: it }?.message ?: "its file is missing"
                        notify(project, NotificationType.ERROR, "No heap report: $reason")
                    }
                }
            }
    }

    private fun notify(
        project: Project,
        type: NotificationType,
        content: String,
    ) = Notification(XtcFileOperations.NOTIFICATIONS, "Ecstasy server heap report", content, type).notify(project)
}

/**
 * The heap report with a dump of the server's heap, which the server analyzes in a JVM of its own: what no cache reaches
 * too, the byte arrays by referrer and the duplicates. Heavy: a full collection, a dump and its parse.
 */
class HeapDumpReportAction : HeapReportAction() {
    override val dump: Boolean = true
}

/** What the progress of a heap dump says. */
internal const val DUMP_PROGRESS = "Ecstasy server heap dump: a full collection, the dump, and its parse in a JVM of its own"
