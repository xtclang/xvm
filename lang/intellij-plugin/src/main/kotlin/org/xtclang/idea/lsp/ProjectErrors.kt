package org.xtclang.idea.lsp

import com.intellij.analysis.problemsView.FileProblem
import com.intellij.analysis.problemsView.HighlightingDuplicateProblem
import com.intellij.analysis.problemsView.ProblemsCollector
import com.intellij.analysis.problemsView.ProblemsProvider
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import org.eclipse.lsp4j.Diagnostic
import org.eclipse.lsp4j.DiagnosticSeverity
import org.xtclang.idea.run.EmbeddedExecution
import org.xvm.lsp.protocol.BuildDiagnostic
import org.xvm.lsp.protocol.BuildResponse

/**
 * The embedded build's errors in the Problems window's Project Errors, for Ecstasy files whose latest language server
 * report has no errors. LSP4IJ lists the server's errors there itself (since 0.30.3), and the server's errors win: a
 * report of a file, an empty one included, takes the build's errors out of it, and a build lists none in a file whose
 * report has errors, so a closed file's errors are listed once, without a Build and after one.
 *
 * IntelliJ fills Project Errors from its ProblemsCollector, and takes a build's errors to it only from a build view's
 * file messages, through its internal BuildViewProblemsService: which views it takes them from, Gradle's and Maven's
 * alone or BuildViewManager's too, differs between its versions. The embedded build reports its errors to the Build
 * window as messages that go to their file and line, not as file messages
 * ([XtcProjectTaskRunner][org.xtclang.idea.run.XtcProjectTaskRunner]), so that on every version this provider is the
 * only source of the build's errors there.
 *
 * The build's errors are [HighlightingDuplicateProblem]s, which IntelliJ leaves out for a file whose highlighting has
 * problems in the collector, as it does a Gradle or Maven build's.
 */
@Service(Service.Level.PROJECT)
internal class ProjectErrors(
    override val project: Project,
) : ProblemsProvider {
    private val lock = Any()

    /** Each file's build errors in Project Errors, replaced as a whole; guarded by [lock]. */
    private var listed = emptyMap<VirtualFile, Set<ProjectError>>()

    /** The files whose latest server report has errors, which LSP4IJ lists; guarded by [lock]. */
    private var reported = emptySet<VirtualFile>()

    /**
     * The server's report of [file], its [diagnostics] as LSP4IJ keeps them now: the build's errors leave the file, and
     * while the report has errors, a build lists none there.
     */
    fun reported(
        file: VirtualFile,
        diagnostics: List<Diagnostic>,
    ) = synchronized(lock) {
        reported = if (diagnostics.any { it.severity in ERRORS }) reported + file else reported - file
        list(file, emptyList())
    }

    /** The server's connection ended, and LSP4IJ took its errors out of Project Errors: a build lists every file's. */
    fun disconnected() = synchronized(lock) { reported = emptySet() }

    /** A build starts: the previous build's errors leave Project Errors, as its messages leave the Build window. */
    fun buildStarted() = synchronized(lock) { listed.keys.forEach { list(it, emptyList()) } }

    /** [build]'s errors that have a file: each file's replace those listed for it, unless its server report has errors. */
    fun built(build: BuildResponse) =
        build.diagnostics
            .mapNotNull { document ->
                EmbeddedExecution.file(document.uri)?.let(LocalFileSystem.getInstance()::findFileByNioFile)?.to(document)
            }.groupBy({ it.first }, { it.second })
            .forEach { (file, documents) ->
                val errors = documents.flatMap { it.diagnostics }.filter { it.severity !in WARNINGS_AND_BELOW }
                synchronized(lock) { if (file !in reported) list(file, errors.map { BuildError(this, file, it) }) }
            }

    /** Lists [errors] as [file]'s, in place of those listed for it. */
    private fun list(
        file: VirtualFile,
        errors: List<ProjectError>,
    ) {
        synchronized(lock) {
            if (project.isDisposed) return
            val collector = ProblemsCollector.getInstance(project)
            val before = listed[file].orEmpty()
            val after = errors.toSet()
            listed = if (after.isEmpty()) listed - file else listed + (file to after)
            (before - after).forEach(collector::problemDisappeared)
            (after - before).forEach(collector::problemAppeared)
        }
    }

    companion object {
        /** The severities of an error in a server's report: one omitted is the client's to choose, and LSP4IJ's is an error. */
        private val ERRORS = setOf(DiagnosticSeverity.Error, null)

        /** The LSP severities of a build's diagnostic that is no error: 2 warning, 3 information, 4 hint. */
        private val WARNINGS_AND_BELOW = 2..4

        fun getInstance(project: Project): ProjectErrors = project.service()
    }
}

/**
 * An error in Project Errors, at its [file]'s line and column, its message's first line as its text. It is a value:
 * two errors with the same file, place, severity, message and code are one problem.
 */
internal sealed class ProjectError(
    final override val provider: ProblemsProvider,
    final override val file: VirtualFile,
    final override val line: Int,
    final override val column: Int,
    /** The LSP severity, 1 for an error. */
    val severity: Int,
    val message: String,
    val code: String?,
) : FileProblem {
    // Problem's contextGroup is @ApiStatus.Experimental; it is left to its default
    final override val text: String
        get() = message.lineSequence().first()

    final override val description: String
        get() = message + code?.let { " [$it]" }.orEmpty()

    private val value
        get() = listOf(file, line, column, severity, message, code)

    final override fun equals(other: Any?): Boolean = other is ProjectError && value == other.value

    final override fun hashCode(): Int = value.hashCode()

    override fun toString(): String = "${file.name}:${line + 1}:${column + 1}: $text"
}

/**
 * An error of the embedded build, which IntelliJ leaves out for a file whose highlighting has problems in the
 * collector. HighlightingDuplicateProblem is @ApiStatus.Experimental; the verifier fails on no experimental API.
 */
private class BuildError(
    provider: ProblemsProvider,
    file: VirtualFile,
    diagnostic: BuildDiagnostic,
) : ProjectError(
        provider,
        file,
        diagnostic.range.start.line,
        diagnostic.range.start.character,
        diagnostic.severity ?: DiagnosticSeverity.Error.value,
        diagnostic.message,
        diagnostic.code,
    ),
    HighlightingDuplicateProblem
