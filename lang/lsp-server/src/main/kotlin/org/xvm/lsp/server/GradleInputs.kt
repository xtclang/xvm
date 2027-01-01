package org.xvm.lsp.server

import org.eclipse.lsp4j.jsonrpc.ResponseErrorException
import org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode
import org.eclipse.lsp4j.services.LanguageClient
import org.slf4j.LoggerFactory
import org.xvm.lsp.adapter.composeCancellable
import org.xvm.lsp.adapter.xdk.XdkBuildModel
import org.xvm.lsp.adapter.xdk.requestFailed
import org.xvm.lsp.protocol.MayRunGradleParams
import org.xvm.lsp.protocol.XtcClientProtocol
import org.xvm.lsp.protocol.notImplemented
import org.xvm.lsp.protocol.unwrapped
import java.io.Closeable
import java.io.File
import java.net.URI
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * Has Gradle make what modules are compiled from and no one edits, such as a bundled web interface or the build's copy of
 * their resources, before the server compiles them. The imported build model says which task makes each module's
 * ([tasks]); a module that has no such inputs ([XdkBuildModel.InputTask.needed]) needs none, and then no Gradle runs. The
 * client says whether Gradle may run (`xtc/mayRunGradle`), as only it knows whether the user trusts the workspace, and
 * shows the run as [progress], which can cancel it. Gradle itself finds which of the tasks have work to do.
 */
internal class GradleInputs(
    private val client: () -> LanguageClient?,
    private val progress: ConnectionProgress? = null,
    private val gradle: GradleRun = GradleRun(::runGradle),
    private val tasks: () -> Map<String, XdkBuildModel.InputTask> = { emptyMap() },
) : Closeable {
    /** One run of Gradle: [paths], the tasks that make what [modules] are compiled from, of the build in [root], a URI. */
    private data class Run(
        val root: String,
        val paths: List<String>,
        val modules: List<String>,
    ) {
        override fun toString() = "${paths.joinToString(" ")} for ${modules.joinToString(", ")}"
    }

    /** The client's answers and the Gradle runs that builds wait for. */
    private val waiting = ConcurrentHashMap.newKeySet<CompletableFuture<*>>()

    /**
     * Has the inputs of [modules] made, and answers what was done, for people to read: the tasks that ran, or, for a client
     * that runs no Gradle, those that did not, as the modules are then compiled from the files that are there. Fails,
     * with the end of Gradle's output, when a task does, as a build from older files would hide that.
     */
    fun make(modules: List<String>): CompletableFuture<List<String>> {
        val known = tasks()
        return modules
            .filter { known[it]?.needed() == true }
            .groupBy { known.getValue(it).root }
            .map { (root, made) -> Run(root, made.map { known.getValue(it).path }.distinct(), made) }
            .fold(CompletableFuture.completedFuture(emptyList())) { before, run ->
                before.composeCancellable { notes -> make(run).thenNote(notes) }
            }
    }

    private fun CompletableFuture<String>.thenNote(notes: List<String>) =
        composeCancellable { CompletableFuture.completedFuture(notes + it) }

    private fun make(run: Run): CompletableFuture<String> =
        outcome { (client() as? XtcClientProtocol)?.mayRunGradle(MayRunGradleParams(run.root)) ?: notImplemented() }
            .composeCancellable { (allowed, failure) ->
                when {
                    failure != null && runsNoGradle(failure) ->
                        CompletableFuture.completedFuture("Gradle did not run $run: the build uses the files that are there")

                    failure != null -> CompletableFuture.failedFuture(failure)

                    allowed != true ->
                        CompletableFuture.failedFuture(
                            requestFailed("Gradle's $run did not run, so nothing was compiled: trust this project to run its Gradle build"),
                        )

                    else -> runTasks(run)
                }
            }

    private fun runTasks(run: Run): CompletableFuture<String> {
        logger.info("making inputs: {} in {}", run, run.root)
        val task = AtomicReference("Starting Gradle")
        return outcome {
            gradle.start(File(URI(run.root)), run.paths, task::set).also { running ->
                progress?.track("Gradle: making the inputs of ${run.modules.joinToString(", ")}", null, running, task::get)
            }
        }.composeCancellable { (printed, failure) ->
            when (failure) {
                null -> {
                    logger.info("made inputs: {}\n{}", run, printed)
                    CompletableFuture.completedFuture("Gradle ran $run")
                }

                else ->
                    CompletableFuture.failedFuture(
                        requestFailed("Gradle's $run failed, so nothing was compiled:\n${failure.message ?: failure}"),
                    )
            }
        }
    }

    /**
     * What [start]'s future ends with, its value or its failure, as a value, as not every failure fails the build.
     * Canceling either cancels the other, and so does the server's end.
     */
    private fun <T> outcome(start: () -> CompletableFuture<T>): CompletableFuture<Pair<T?, Throwable?>> {
        val started = start()
        waiting += started
        val outcome = CompletableFuture<Pair<T?, Throwable?>>()
        outcome.whenComplete { _, _ -> if (outcome.isCancelled) started.cancel(true) }
        started.whenComplete { value, failure ->
            waiting -= started
            if (started.isCancelled) outcome.cancel(true) else outcome.complete(value to failure?.unwrapped())
        }
        return outcome
    }

    /** Ends the Gradle runs that builds still wait for, as the server stops. */
    override fun close() = waiting.toList().forEach { it.cancel(true) }

    private companion object {
        val logger = LoggerFactory.getLogger(GradleInputs::class.java)

        /** Whether a client that answered with [failure] has no `xtc/mayRunGradle`. */
        fun runsNoGradle(failure: Throwable): Boolean =
            (failure as? ResponseErrorException)?.responseError?.code == ResponseErrorCode.MethodNotFound.value
    }
}
