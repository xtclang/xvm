package org.xvm.lsp.adapter.xdk

import org.xvm.lsp.model.CompilationResult
import java.util.concurrent.CompletableFuture

/**
 * Captured compilation inputs and scheduling state for one module analysis. Later workspace changes
 * create a new request rather than mutating these inputs.
 */
internal class CompileRequest(
    val scope: String,
    val uri: String,
    val overlays: Map<String, String>,
    val dependencies: XdkDependencies,
    val project: XdkProject,
    val problem: String?,
    trace: CompilerQueueTrace,
    work: (CompileRequest) -> Unit,
    /** An embedded build's compile: ends when the build is cancelled, never superseded by an edit. */
    val buildCancelled: (() -> Boolean)? = null,
    /** The roots of the other discovered modules that declare this scope's module name, of which the graph takes none. */
    val duplicateOf: List<String> = emptyList(),
) {
    val result = CompletableFuture<CompilationResult>()

    /** A build's compile runs inside the build's own queued task, so it registers no work of its own. */
    private val queued = if (buildCancelled == null) trace.task("compile", scope, result) { work(this) } else null

    /** The queued work of an editor compile. */
    val task: CompilerQueueTrace.Work get() = checkNotNull(queued) { "A build compile is never queued on its own" }

    /** How far this analysis has got in reading its sources, which a file event during it is judged against. */
    @Volatile
    var sources: SourceRead = SourceRead.Pending

    /** Set, on an XDK copy's compile, by a project's work that it must not keep waiting: it runs again after it. */
    @Volatile
    var preempted = false

    /**
     * The compile that replaced this one as a member of the graph opened with its file's text, which reads what
     * this one reads: the queries on this one go on, on it.
     */
    @Volatile
    var successor: CompileRequest? = null

    /** Records what [capture] read, so a file event during the analysis is judged against it. */
    fun <T> reading(
        inputs: (T) -> XdkSources.Inputs?,
        capture: () -> T,
    ): T {
        sources = SourceRead.Reading
        return capture().also { sources = SourceRead.Read(inputs(it)) }
    }
}

/** How far an analysis has got in reading its sources from disk and the editor's buffers. */
internal sealed interface SourceRead {
    /** Not read yet: it reads the files as they are after every file event received so far. */
    data object Pending : SourceRead

    /** Being read: a file may have been read before or after a change to it. */
    data object Reading : SourceRead

    /** Read; null when the analysis compiles only an open buffer. */
    data class Read(
        val inputs: XdkSources.Inputs?,
    ) : SourceRead
}
