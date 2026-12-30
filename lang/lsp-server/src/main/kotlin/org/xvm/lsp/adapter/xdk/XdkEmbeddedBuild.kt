package org.xvm.lsp.adapter.xdk

import org.eclipse.lsp4j.jsonrpc.ResponseErrorException
import org.eclipse.lsp4j.jsonrpc.messages.ResponseError
import org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.xvm.lsp.model.Diagnostic
import org.xvm.lsp.model.Location
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException

/**
 * An embedded build of [order], with the open documents' text, the source graph and the dependencies as they were when the
 * build was asked for: later edits, graphs and dependencies are not part of it. Files that are not open are read from
 * disk as each attempt at the build starts.
 */
internal class XdkEmbeddedBuild(
    private val engine: XdkCompileEngine,
    private val trace: CompilerQueueTrace,
    private val scope: String,
    private val order: List<XdkSourceModule>,
    /** The text of the open documents, saved or not. */
    private val overlays: Map<String, String>,
    private val dependencies: XdkDependencies,
    private val project: XdkProject,
    /** Why the source graph cannot be built, if it cannot. */
    private val problem: String?,
    /** The workspace folder whose embedded build directory takes the modules. */
    private val folder: File,
    private val rebuild: Boolean,
    private val write: Boolean,
) {
    /**
     * Compiles [order] from [overlays] through the same closure compile as editor analysis, so a module
     * whose sources and dependency revisions are unchanged since it was last compiled is not compiled
     * again, unless [rebuild]. Runs on the compiler worker.
     */
    fun run(cancelled: () -> Boolean): XdkBuildResult {
        if (problem != null) {
            return XdkBuild.failed(
                folder,
                Diagnostic(
                    Location(scope, 0, 0, 0, 0),
                    Diagnostic.Severity.ERROR,
                    problem,
                    Diagnostic.Codes.SOURCE_GRAPH,
                    Diagnostic.SOURCE,
                ),
            )
        }
        val binaries =
            XdkDependencies(
                dependencies.modules
                    .filterKeys { it !in project.modules }
                    .values
                    .toList(),
            )
        val finish = if (write) ::written else XdkBuild::compiled
        if (order.isEmpty()) return finish(emptyList(), binaries, folder)
        // a compile ends cancelled when its modules' files change on disk while it runs: an editor's compile runs
        // again on the change's file event, but nothing runs a build again, so it compiles again itself, from the
        // files as they are then, as when the editor saves a file just as the build for a run starts
        repeat(MAX_BUILD_ATTEMPTS) { attempt ->
            val built = compile(binaries, finish, cancelled)
            if (built != null || cancelled()) return built ?: XdkBuild.cancelled(folder)
            logger.info(
                "embedded build: scope={} inputs changed while compiling, attempt {} of {}",
                scope,
                attempt + 1,
                MAX_BUILD_ATTEMPTS,
            )
        }
        // the build says why it stopped, which no one cancelled, and not only the log
        return XdkBuild.cancelled(folder).copy(
            diagnostics =
                listOf(
                    Diagnostic(
                        Location(scope, 0, 0, 0, 0),
                        Diagnostic.Severity.ERROR,
                        "The build stopped: its modules' files changed on disk while it compiled, each of the " +
                            "$MAX_BUILD_ATTEMPTS times it compiled them",
                        Diagnostic.Codes.BUILD_INPUTS_CHANGED,
                        Diagnostic.SOURCE,
                    ),
                ),
        )
    }

    /**
     * One compile of [order], as [run] describes; null when it ended cancelled, by [cancelled] or by a
     * change of its modules' files on disk while it compiled.
     */
    private fun compile(
        binaries: XdkDependencies,
        finish: (List<XdkBuildModule>, XdkDependencies, File) -> XdkBuildResult,
        cancelled: () -> Boolean,
    ): XdkBuildResult? {
        val request = CompileRequest(scope, scope, overlays, dependencies, project, null, trace, {}, buildCancelled = cancelled)
        return try {
            val modules =
                engine.build(request, order, { !rebuild }) { module, analysis, reused, sources ->
                    XdkBuildModule(
                        module,
                        analysis.artifact?.takeIf { analysis.succeeded },
                        analysis.diagnostics,
                        skipped = analysis.diagnostics.any { it.code == Diagnostic.Codes.DEPENDENCY_FAILED },
                        reused = reused,
                        sources =
                            sources
                                ?.inputs
                                ?.text
                                ?.entries
                                ?.associate { (file, text) -> sources.uri(file) to XdkBuild.sha256(text) }
                                .orEmpty(),
                        texts = sources?.inputs?.text.orEmpty(),
                        dependencies = analysis.inputs.modules.mapValues { (_, artifact) -> artifact.revision },
                    )
                }
            finish(modules, binaries, folder)
        } catch (_: CancellationException) {
            null
        }
    }

    /** What the compile produced, written as [XdkBuild.write] does; the request fails when that cannot be written. */
    private fun written(
        modules: List<XdkBuildModule>,
        binaries: XdkDependencies,
        folder: File,
    ): XdkBuildResult =
        try {
            XdkBuild.write(modules, binaries, folder)
        } catch (failure: IOException) {
            throw requestFailed("The compiled modules could not be written: ${failure.message}")
        }

    private companion object {
        /** A build compiles again when its files change on disk as it compiles; only a file that keeps changing needs a third. */
        const val MAX_BUILD_ATTEMPTS = 3

        val logger: Logger = LoggerFactory.getLogger(XdkEmbeddedBuild::class.java)
    }
}

/**
 * A request failure with the reason, which the editors show, and not an internal error, which lsp4j logs with its
 * stack trace and answers with "Internal error." alone (#926).
 */
internal fun requestFailed(reason: String) = ResponseErrorException(ResponseError(ResponseErrorCode.RequestFailed, reason, null))
