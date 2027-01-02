package org.xtclang.idea.run

import com.intellij.execution.filters.Filter
import com.intellij.execution.filters.LazyFileHyperlinkInfo
import com.intellij.execution.process.ProcessHandler
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDocumentManager
import com.redhat.devtools.lsp4ij.LanguageServerManager
import org.xtclang.idea.lsp.CompilerSettings
import org.xtclang.idea.snapshot
import org.xvm.lsp.protocol.BuildResponse
import org.xvm.lsp.protocol.RunExitedParams
import org.xvm.lsp.protocol.RunGradleParams
import org.xvm.lsp.protocol.RunOutputParams
import org.xvm.lsp.protocol.RunParams
import org.xvm.lsp.protocol.TestEvent
import org.xvm.lsp.protocol.TestEventParams
import org.xvm.lsp.protocol.XtcServerProtocol
import java.net.URI
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

/**
 * Embedded build and run: the language server compiles into memory, and its execution worker runs the result.
 * The Build command also has it write the modules to the workspace's embedded output directory. This is the
 * counterpart of building and running with Gradle, chosen by [XtcBuildSettings].
 */
internal object EmbeddedExecution {
    /** The project's Ecstasy language server, started if it is not running yet. */
    fun server(project: Project): CompletableFuture<XtcServerProtocol> =
        LanguageServerManager
            .getInstance(project)
            .getLanguageServer(CompilerSettings.SERVER_ID)
            .thenCompose { item ->
                item?.initializedServer
                    ?: CompletableFuture.failedFuture(IllegalStateException("The Ecstasy language server is not available"))
            }.thenApply { it as XtcServerProtocol }

    /**
     * Completes once the Ecstasy language server has every edit of the documents it has open. Builds and runs use
     * the text the server holds, saved or not, so nothing is saved here; IntelliJ saves before a run on its own.
     * LSP4IJ sends an edit once its document is committed, and a request can reach the server before it (LSP4IJ
     * #1729), so the documents are committed and their pending changes sent before a build or run is requested.
     */
    fun editsSent(project: Project): CompletableFuture<Void> {
        ApplicationManager.getApplication().invokeAndWait { PsiDocumentManager.getInstance(project).commitAllDocuments() }
        return LanguageServerManager
            .getInstance(project)
            .getLanguageServer(CompilerSettings.SERVER_ID)
            .thenCompose { item ->
                val synchronizers =
                    item
                        ?.openedDocuments
                        .orEmpty()
                        .mapNotNull { it.synchronizer }
                CompletableFuture.allOf(
                    *synchronizers.map { sync -> sync.didOpenFuture.thenCompose { sync.flushPendingChanges() } }.toTypedArray(),
                )
            }
    }

    /**
     * An embedded run of [request] as a process: [project]'s language server runs it once it has the edits made so
     * far, and the console says so when the project's Gradle settings do not apply.
     */
    fun runHandler(
        project: Project,
        request: RunParams,
        label: String,
    ): EmbeddedRunProcessHandler {
        val editsSent = editsSent(project)
        return EmbeddedRunProcessHandler(
            ServerRunSessions.getInstance(project),
            { server(project).thenCombine(editsSent) { server, _ -> server } },
            request,
            label,
            XtcBuildSettings.gradleNotUsed(project.basePath?.let { Path.of(it) }),
        )
    }

    /**
     * A run of Gradle with [arguments], its tasks and options, in [project]'s directory, as a process, by the language
     * server, as the run [runId], if given. When Gradle finds no such task, a notice tells the user to import the Gradle build.
     */
    fun gradleHandler(
        project: Project,
        arguments: List<String>,
        runId: String? = null,
    ): ProcessHandler {
        val root = checkNotNull(project.basePath) { "${project.name} has no directory whose Gradle build could run" }
        return GradleRunProcessHandler(
            ServerRunSessions.getInstance(project),
            { server(project) },
            RunGradleParams(Path.of(root).toUri().toString(), arguments, runId ?: UUID.randomUUID().toString()),
        ).also { missingTask(it, project) }
    }

    /** The file a diagnostic URI names, or null for a URI that is not a local file. */
    fun file(uri: String): Path? = runCatching { Path.of(URI(uri)) }.getOrNull()
}

/** Links the `file:line:column:` lines of a build's [BuildResponse.summary] in a run console. */
internal class DiagnosticLinks(
    private val project: Project,
) : Filter {
    override fun applyFilter(
        line: String,
        entireLength: Int,
    ): Filter.Result? {
        val match = LOCATION.find(line) ?: return null
        val (path, row, column) = match.destructured
        val start = entireLength - line.length + match.range.first
        // the link covers `file:line:column`, not the separator after it
        return Filter.Result(
            start,
            start + match.value.length - 2,
            LazyFileHyperlinkInfo(project, path, row.toInt() - 1, column.toInt() - 1),
        )
    }

    private companion object {
        val LOCATION = Regex("""^(.+?\.x):(\d+):(\d+): """)
    }
}

/** Links [XtcBuildSettings.SETTINGS_PAGE] in a run console or the Build tool window to that settings page. */
internal object BuildSettingsLink : Filter {
    override fun applyFilter(
        line: String,
        entireLength: Int,
    ): Filter.Result? {
        val offset = line.indexOf(XtcBuildSettings.SETTINGS_PAGE)
        if (offset < 0) return null
        val start = entireLength - line.length + offset
        return Filter.Result(
            start,
            start + XtcBuildSettings.SETTINGS_PAGE.length,
            { project -> ShowSettingsUtil.getInstance().showSettingsDialog(project, XtcBuildConfigurable::class.java) },
        )
    }
}

/**
 * Routes a project's run notifications to their consoles. The server reports by the run ID the client
 * chose, so a session is registered before its run is requested.
 */
@Service(Service.Level.PROJECT)
class ServerRunSessions {
    private val sessions = ConcurrentHashMap<String, Session>()

    interface Session {
        /** What the run printed, to its standard error for an [error], which only Gradle's output tells apart. */
        fun output(
            text: String,
            error: Boolean = false,
        )

        /** An event of the tests the run runs, which the server sends apart from the output. */
        fun tested(event: TestEvent) {}

        fun exited(
            exitCode: Long?,
            error: String?,
        )
    }

    fun register(
        runId: String,
        session: Session,
    ) {
        sessions[runId] = session
    }

    fun remove(runId: String) {
        sessions.remove(runId)
    }

    /** Whether the language server runs a program or Gradle, which would end with it. */
    val active: Boolean get() = sessions.isNotEmpty()

    fun output(params: RunOutputParams) {
        sessions[params.runId]?.output(params.text, params.error == true)
    }

    fun tested(params: TestEventParams) {
        params.event?.let { sessions[params.runId]?.tested(it) }
    }

    fun exited(params: RunExitedParams) {
        sessions.remove(params.runId)?.exited(params.exitCode, params.error)
    }

    /** A stopped or restarted language server takes its execution worker, and every run, with it. */
    fun endAll(reason: String) {
        sessions.keys.snapshot().forEach { sessions.remove(it)?.exited(null, reason) }
    }

    companion object {
        fun getInstance(project: Project): ServerRunSessions = project.getService(ServerRunSessions::class.java)
    }
}
