package org.xvm.lsp.server

import org.eclipse.lsp4j.services.LanguageClient
import org.slf4j.LoggerFactory
import org.xvm.lsp.adapter.composeCancellable
import org.xvm.lsp.adapter.xdk.requestFailed
import org.xvm.lsp.protocol.MayRunGradleParams
import org.xvm.lsp.protocol.XtcClientProtocol
import org.xvm.lsp.protocol.notImplemented
import org.xvm.lsp.protocol.unwrapped
import org.xvm.lsp.util.snapshot
import java.io.Closeable
import java.io.File
import java.net.URI
import java.nio.file.Path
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
    private val gradle: Gradle = ToolingGradle(),
) : Closeable {
    /** The client's answers and the runs that are waited for. */
    private val waiting = ConcurrentHashMap.newKeySet<CompletableFuture<*>>()

    @Volatile
    private var closed = false

    /**
     * The build in the directory [root], a URI, once the client says that the user trusts it; fails where that is not so. The
     * client is asked about the directory whose scripts Gradle runs ([buildRoot]), by its real path, which Gradle then gets.
     */
    fun trusted(root: String): CompletableFuture<TrustedBuild> =
        waitFor(
            // not on the connection's thread, as the directory may be on a slow disk
            CompletableFuture.supplyAsync { real(directory(root)).let { it to buildRoot(it) } }.composeCancellable { (real, build) ->
                // a path's URI, as a file's own has a network folder's server in the path, which VS Code refuses
                val asked = MayRunGradleParams(build.toPath().toUri().toString())
                ((client() as? XtcClientProtocol)?.mayRunGradle(asked) ?: notImplemented()).composeCancellable { allowed ->
                    if (allowed) {
                        CompletableFuture.completedFuture(TrustedBuild(real))
                    } else {
                        CompletableFuture.failedFuture(requestFailed("Gradle may not run in $build, as it is not trusted"))
                    }
                }
            },
        )

    /** A build, in the directory [root], that the user trusts, so that Gradle may run it; [trusted] gives it. */
    inner class TrustedBuild internal constructor(
        private val root: File,
    ) {
        /**
         * Runs [tasks]; the result is what Gradle printed. A run with a [title] is shown as progress with the task that runs;
         * one without is for a request that the client shows itself.
         */
        fun run(
            tasks: List<String>,
            title: String? = null,
        ): CompletableFuture<String> {
            val task = AtomicReference("Starting Gradle")
            return logged(tasks, gradle.run(root, tasks, task::set))
                .also { run -> title?.let { progress?.track(it, null, run, task::get) } }
        }

        /** The tasks named [name] of the builds in the build tree. */
        fun find(name: String): CompletableFuture<GradleTasks> = logged(listOf("(find $name)"), gradle.find(root, name))

        /** Runs a command line's [arguments] with [console] as its input and output, until it ends or [stop] does. */
        fun command(
            arguments: List<String>,
            console: GradleConsole,
            stop: CompletableFuture<*>,
        ): CompletableFuture<Unit> = logged(arguments, gradle.command(root, arguments, console, stop))

        /** [run] of Gradle with [arguments], which is itself the answer, as a cancel of a stage after it would not stop it. */
        private fun <T> logged(
            arguments: List<String>,
            run: CompletableFuture<T>,
        ): CompletableFuture<T> {
            logger.info("running Gradle in {}: {}", root, arguments)
            run.whenComplete { printed, failure ->
                when {
                    failure == null -> logger.info("Gradle ran {}\n{}", arguments, (printed as? String).orEmpty())

                    run.isCancelled -> logger.info("Gradle was stopped: {}", arguments)

                    // such as a failed test, which is no fault of the server's
                    (failure.unwrapped() as? GradleFailure)?.printed == true ->
                        logger.info("Gradle failed: {}\n{}", arguments, failure.message)

                    else -> logger.warn("Gradle failed: {}", arguments, failure)
                }
            }
            return waitFor(run)
        }
    }

    private fun <T> waitFor(result: CompletableFuture<T>): CompletableFuture<T> {
        waiting += result
        result.whenComplete { _, _ -> waiting -= result }
        // after it is added, so that either this or close() stops it
        if (closed) result.cancel(true)
        return result
    }

    override fun close() {
        closed = true
        waiting.snapshot().forEach { it.cancel(true) }
    }

    companion object {
        private val logger = LoggerFactory.getLogger(GradleRuns::class.java)

        private val SETTINGS = listOf("settings.gradle.kts", "settings.gradle", "settings.gradle.dcl")

        /**
         * The root of the build that Gradle runs in [directory]: the nearest directory with settings, at it or above it, but
         * not above a `buildSrc`, which is a build of its own.
         */
        fun buildRoot(directory: File): File =
            generateSequence(directory) { each -> each.parentFile.takeUnless { directory.name == "buildSrc" } }
                .firstOrNull { each -> SETTINGS.any { each.resolve(it).isFile } } ?: directory

        private fun real(directory: File): File = runCatching { directory.canonicalFile }.getOrDefault(directory)

        /** The directory that [uri], a build's, names, which on Windows may be on another machine or in WSL. */
        fun directory(uri: String): File = Path.of(URI(uri)).toFile()
    }
}

/**
 * What this future ends with, its value or its failure, as a value; its own cancel is a failure as well. Canceling the
 * outcome cancels it.
 */
internal fun <T> CompletableFuture<T>.outcome(): CompletableFuture<Pair<T?, Throwable?>> {
    val outcome = CompletableFuture<Pair<T?, Throwable?>>()
    outcome.whenComplete { _, _ -> if (outcome.isCancelled) cancel(true) }
    whenComplete { value, failure -> outcome.complete(value to failure?.unwrapped()) }
    return outcome
}
