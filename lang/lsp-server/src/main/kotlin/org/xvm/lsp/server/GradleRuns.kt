package org.xvm.lsp.server

import org.eclipse.lsp4j.services.LanguageClient
import org.slf4j.LoggerFactory
import org.xvm.lsp.protocol.MayRunGradleParams
import org.xvm.lsp.protocol.XtcClientProtocol
import org.xvm.lsp.protocol.notImplemented
import org.xvm.lsp.protocol.unwrapped
import java.io.Closeable
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * The server's runs of Gradle. The client says whether Gradle may run (`xtc/mayRunGradle`), as only it knows whether the
 * user trusts the workspace, and shows a run that has a title as [progress], which can cancel it. The server's end stops
 * them all.
 */
internal class GradleRuns(
    private val client: () -> LanguageClient?,
    private val progress: ConnectionProgress? = null,
    private val gradle: Gradle = ToolingGradle,
) : Closeable {
    /** The client's answers and the runs that are waited for. */
    private val waiting = ConcurrentHashMap.newKeySet<CompletableFuture<*>>()

    /** Whether Gradle may run the build in the directory [root], a URI; fails where the client does not know. */
    fun allowed(root: String): CompletableFuture<Boolean> =
        waitFor((client() as? XtcClientProtocol)?.mayRunGradle(MayRunGradleParams(root)) ?: notImplemented())

    /**
     * Runs [tasks] of the build in [root]; the result is what Gradle printed. A run with a [title] is shown as progress with
     * the task that runs; one without is for a request that the client shows itself.
     */
    fun run(
        root: File,
        tasks: List<String>,
        title: String? = null,
    ): CompletableFuture<String> {
        logger.info("running Gradle in {}: {}", root, tasks)
        val task = AtomicReference("Starting Gradle")
        return waitFor(gradle.run(root, tasks, task::set))
            .also { run -> title?.let { progress?.track(it, null, run, task::get) } }
            // the run itself is the answer, as a cancel of a stage after it would not stop it
            .also { run -> run.whenComplete { printed, _ -> printed?.let { logger.info("Gradle ran {}\n{}", tasks, it) } } }
    }

    /** The tasks named [name] of the builds in the build tree of [root]. */
    fun find(
        root: File,
        name: String,
    ): CompletableFuture<GradleTasks> = waitFor(gradle.find(root, name))

    /** Runs a command line's [arguments] for the build in [root], with [console] as its input and output. */
    fun command(
        root: File,
        arguments: List<String>,
        console: GradleConsole,
    ): CompletableFuture<Unit> {
        logger.info("running Gradle in {}: {}", root, arguments)
        return waitFor(gradle.command(root, arguments, console))
    }

    private fun <T> waitFor(result: CompletableFuture<T>): CompletableFuture<T> {
        waiting += result
        result.whenComplete { _, _ -> waiting -= result }
        return result
    }

    override fun close() = waiting.toList().forEach { it.cancel(true) }

    private companion object {
        val logger = LoggerFactory.getLogger(GradleRuns::class.java)
    }
}

/** What this future ends with, its value or its failure, as a value; canceling either cancels the other. */
internal fun <T> CompletableFuture<T>.outcome(): CompletableFuture<Pair<T?, Throwable?>> {
    val outcome = CompletableFuture<Pair<T?, Throwable?>>()
    outcome.whenComplete { _, _ -> if (outcome.isCancelled) cancel(true) }
    whenComplete { value, failure -> if (isCancelled) outcome.cancel(true) else outcome.complete(value to failure?.unwrapped()) }
    return outcome
}
