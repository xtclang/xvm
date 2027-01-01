package org.xvm.lsp.server

import org.eclipse.lsp4j.FileChangeType
import org.eclipse.lsp4j.FileEvent
import org.eclipse.lsp4j.jsonrpc.ResponseErrorException
import org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode
import org.xvm.lsp.adapter.composeCancellable
import org.xvm.lsp.adapter.xdk.XdkBuildModel
import org.xvm.lsp.adapter.xdk.requestFailed
import java.io.File
import java.net.URI
import java.util.concurrent.CompletableFuture

/**
 * Has Gradle make what modules are compiled from and no one edits, such as a bundled web interface or the build's copy of
 * their resources, before the server compiles them. The imported build model says which task makes each module's
 * ([tasks]); a module that has no such inputs ([XdkBuildModel.InputTask.needed]) needs none, and then no Gradle runs.
 * Gradle itself finds which of the tasks have work to do. Each run's changes to the modules' resources go to [changed] at
 * once, as an editor's own file events are late or, for a folder that is new, missing.
 */
internal class GradleInputs(
    private val gradle: GradleRuns,
    private val changed: (List<FileEvent>) -> Unit = {},
    private val tasks: () -> Map<String, XdkBuildModel.InputTask> = { emptyMap() },
) {
    /**
     * One run of Gradle: [paths], the tasks that make what [modules] are compiled from, of the build in [root], a URI, and
     * the modules' [resources] folders.
     */
    private data class Run(
        val root: String,
        val paths: List<String>,
        val modules: List<String>,
        val resources: List<File>,
    ) {
        override fun toString() = "${paths.joinToString(" ")} for ${modules.joinToString(", ")}"
    }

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
            .map { (root, made) ->
                val inputs = made.map(known::getValue)
                Run(root, inputs.map { it.path }.distinct(), made, inputs.flatMap { it.resources }.distinct())
            }.fold(CompletableFuture.completedFuture(emptyList())) { before, run ->
                before.composeCancellable { notes -> make(run).thenNote(notes) }
            }
    }

    private fun CompletableFuture<String>.thenNote(notes: List<String>) =
        composeCancellable { CompletableFuture.completedFuture(notes + it) }

    private fun make(run: Run): CompletableFuture<String> =
        gradle.allowed(run.root).outcome().composeCancellable { (allowed, failure) ->
            when {
                failure != null && runsNoGradle(failure) ->
                    CompletableFuture.completedFuture("Gradle did not run $run: the build uses the files that are there")

                failure != null -> CompletableFuture.failedFuture(failure)

                allowed != true -> failed("Gradle's $run did not run, so nothing was compiled: trust this project to run its Gradle build")

                else -> runTasks(run)
            }
        }

    private fun runTasks(run: Run): CompletableFuture<String> {
        val before = files(run.resources)
        return gradle
            .run(File(URI(run.root)), run.paths, "Gradle: making the inputs of ${run.modules.joinToString(", ")}")
            .outcome()
            .composeCancellable { (_, failure) ->
                // a failed run may have made some of them
                changes(before, files(run.resources)).takeIf { it.isNotEmpty() }?.let(changed)
                when (failure) {
                    null -> CompletableFuture.completedFuture("Gradle ran $run")
                    else -> failed("Gradle's $run failed, so nothing was compiled:\n${failure.message ?: failure}")
                }
            }
    }

    private companion object {
        fun failed(message: String): CompletableFuture<String> = CompletableFuture.failedFuture(requestFailed(message))

        /** The files below [folders], each with when it was written and its length, which tell whether it is written again. */
        fun files(folders: List<File>): Map<File, Pair<Long, Long>> =
            folders.flatMap { it.walk().filter(File::isFile) }.associateWith { it.lastModified() to it.length() }

        /** What happened to the files that were as [before] says and are as [after] says. */
        fun changes(
            before: Map<File, Pair<Long, Long>>,
            after: Map<File, Pair<Long, Long>>,
        ): List<FileEvent> =
            (before.keys + after.keys).filter { before[it] != after[it] }.map { file ->
                val type =
                    when (file) {
                        !in before -> FileChangeType.Created
                        !in after -> FileChangeType.Deleted
                        else -> FileChangeType.Changed
                    }
                FileEvent(file.toPath().toUri().toString(), type)
            }

        /** Whether a client that answered with [failure] has no `xtc/mayRunGradle`. */
        fun runsNoGradle(failure: Throwable): Boolean =
            (failure as? ResponseErrorException)?.responseError?.code == ResponseErrorCode.MethodNotFound.value
    }
}
