package org.xvm.lsp.server

import org.eclipse.lsp4j.FileChangeType
import org.eclipse.lsp4j.FileEvent
import org.eclipse.lsp4j.jsonrpc.ResponseErrorException
import org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode
import org.xvm.lsp.adapter.composeCancellable
import org.xvm.lsp.adapter.xdk.XdkBuildModel
import org.xvm.lsp.adapter.xdk.requestFailed
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

/**
 * Has Gradle make what modules are compiled from and no one edits, such as a bundled web interface or the build's copy of
 * their resources, before the server compiles them. The imported build model says which task makes each module's
 * ([tasks]); a module that has no such inputs ([XdkBuildModel.InputTask.needed]) needs none, and then no Gradle runs.
 * Gradle itself finds which of the tasks have work to do. Each run's changes to the modules' resources go to [changed] at
 * once, as an editor's own file events are late or, for a folder that is new, missing; those of a run that was stopped go
 * there after the next one.
 */
internal class GradleInputs(
    private val gradle: GradleRuns,
    private val changed: (List<FileEvent>) -> Unit,
    private val tasks: () -> Map<String, XdkBuildModel.InputTask>,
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

    /** The files of each resources folder as [changed] last heard of them, or as the first run found them. */
    private val known = ConcurrentHashMap<File, Map<File, Pair<Long, Long>>>()

    /**
     * Has the inputs of [modules] made, and answers what was done, for people to read: the tasks that ran, or, for a client
     * that runs no Gradle, those that did not, as the modules are then compiled from the files that are there. Fails,
     * with the end of Gradle's output, when a task does, as a build from older files would hide that.
     */
    fun make(modules: List<String>): CompletableFuture<List<String>> {
        val inputTasks = tasks().filterKeys(modules.toSet()::contains)
        if (inputTasks.isEmpty()) return CompletableFuture.completedFuture(emptyList())
        // not on the connection's thread, as the folders may be large
        return CompletableFuture.supplyAsync { runs(modules, inputTasks) }.composeCancellable { runs ->
            runs.fold(CompletableFuture.completedFuture(emptyList())) { before, run ->
                before.composeCancellable { notes -> make(run).thenNote(notes) }
            }
        }
    }

    /** The runs that make the inputs of those of [modules] whose task has something to do, in their order. */
    private fun runs(
        modules: List<String>,
        inputTasks: Map<String, XdkBuildModel.InputTask>,
    ): List<Run> {
        // the modules of a source set have one task, whose folders are searched once
        val needed = inputTasks.values.toSet().filterTo(HashSet()) { it.needed() }
        return modules
            .filter { inputTasks[it] in needed }
            .groupBy { inputTasks.getValue(it).root }
            .map { (root, made) ->
                val inputs = made.map(inputTasks::getValue)
                Run(root, inputs.map { it.path }.distinct(), made, inputs.flatMap { it.resources }.distinct())
            }
    }

    private fun CompletableFuture<String>.thenNote(notes: List<String>) =
        composeCancellable { CompletableFuture.completedFuture(notes + it) }

    private fun make(run: Run): CompletableFuture<String> =
        gradle.trusted(run.root).outcome().composeCancellable { (build, failure) ->
            when {
                build != null -> runTasks(build, run)

                runsNoGradle(failure) ->
                    CompletableFuture.completedFuture("Gradle did not run $run: the build uses the files that are there")

                else -> failed("Gradle's $run did not run, so nothing was compiled: ${failure?.message ?: failure}")
            }
        }

    private fun runTasks(
        build: GradleRuns.TrustedBuild,
        run: Run,
    ): CompletableFuture<String> =
        // not on the connection's thread, which the client's answer comes on, as the folders may be large
        CompletableFuture.runAsync { run.resources.forEach { known.computeIfAbsent(it, ::files) } }.composeCancellable {
            build
                .run(run.paths, "Gradle: making the inputs of ${run.modules.joinToString(", ")}")
                .outcome()
                .composeCancellable { (_, failure) ->
                    // a failed run may have made some of them
                    run.resources
                        .flatMap { folder -> files(folder).let { changes(known.put(folder, it).orEmpty(), it) } }
                        .takeIf { it.isNotEmpty() }
                        ?.let(changed)
                    when (failure) {
                        null -> CompletableFuture.completedFuture("Gradle ran $run")

                        is CancellationException -> failed("Gradle's $run was canceled, so nothing was compiled")

                        else ->
                            failed(
                                "Gradle's $run failed, so nothing was compiled. If the build has changed since its import, " +
                                    "import it again.\n${failure.message ?: failure}",
                            )
                    }
                }
        }

    private companion object {
        fun failed(message: String): CompletableFuture<String> = CompletableFuture.failedFuture(requestFailed(message))

        /** The files below [folder], each with when it was written and its length, which tell whether it is written again. */
        fun files(folder: File): Map<File, Pair<Long, Long>> =
            folder.walk().filter(File::isFile).associateWith { it.lastModified() to it.length() }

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
        fun runsNoGradle(failure: Throwable?): Boolean =
            (failure as? ResponseErrorException)?.responseError?.code == ResponseErrorCode.MethodNotFound.value
    }
}
