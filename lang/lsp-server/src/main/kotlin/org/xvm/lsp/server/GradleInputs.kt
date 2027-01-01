package org.xvm.lsp.server

import org.eclipse.lsp4j.jsonrpc.ResponseErrorException
import org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode
import org.eclipse.lsp4j.services.LanguageClient
import org.slf4j.LoggerFactory
import org.xvm.lsp.adapter.composeCancellable
import org.xvm.lsp.adapter.xdk.XdkBuildModel
import org.xvm.lsp.adapter.xdk.requestFailed
import org.xvm.lsp.protocol.MakeInputsParams
import org.xvm.lsp.protocol.MakeInputsResult
import org.xvm.lsp.protocol.XtcClientProtocol
import org.xvm.lsp.protocol.notImplemented
import org.xvm.lsp.protocol.unwrapped
import java.io.Closeable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

/**
 * Has Gradle make what modules are compiled from and no one edits, such as a bundled web interface or the build's copy of
 * their resources, before the server compiles them. The imported build model says which task makes each module's
 * ([tasks]); a module that has no such inputs ([XdkBuildModel.InputTask.needed]) needs none, and then no Gradle runs. The
 * editor runs the tasks (`xtc/makeInputs`), as only it knows whether the user trusts the workspace and can show and stop
 * them. Gradle itself finds which of them have work to do.
 */
internal class GradleInputs(
    private val client: () -> LanguageClient?,
    private val tasks: () -> Map<String, XdkBuildModel.InputTask>,
) : Closeable {
    /** The requests that the client has not answered. */
    private val asking = ConcurrentHashMap.newKeySet<CompletableFuture<MakeInputsResult>>()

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
            .map { (root, made) -> MakeInputsParams(root, made.map { known.getValue(it).path }.distinct(), made) }
            .fold(CompletableFuture.completedFuture(emptyList())) { before, params ->
                before.composeCancellable { notes -> make(params).thenNote(notes) }
            }
    }

    private fun CompletableFuture<String>.thenNote(notes: List<String>) =
        composeCancellable { CompletableFuture.completedFuture(notes + it) }

    private fun make(params: MakeInputsParams): CompletableFuture<String> {
        val made = "${params.tasks.joinToString(" ")} for ${params.modules.joinToString(", ")}"
        logger.info("making inputs: {} in {}", made, params.root)
        val asked = (client() as? XtcClientProtocol)?.makeInputs(params) ?: notImplemented()
        asking += asked
        // the answer as a value, as a failure of the request can mean that the client runs no Gradle
        val answered = CompletableFuture<Pair<MakeInputsResult?, Throwable?>>()
        answered.whenComplete { _, _ -> if (answered.isCancelled) asked.cancel(true) }
        asked.whenComplete { result, failure ->
            asking -= asked
            answered.complete(result to failure?.unwrapped())
        }
        return answered.composeCancellable { (result, failure) ->
            when {
                failure != null && runsNoGradle(failure) ->
                    CompletableFuture.completedFuture("Gradle did not run $made: the build uses the files that are there")

                failure != null -> CompletableFuture.failedFuture(failure)

                result?.exitCode == 0 -> CompletableFuture.completedFuture("Gradle ran $made")

                else -> CompletableFuture.failedFuture(requestFailed(failed(made, result)))
            }
        }
    }

    /** Ends the Gradle runs that builds still wait for, as the server stops. */
    override fun close() = asking.toList().forEach { it.cancel(true) }

    private companion object {
        val logger = LoggerFactory.getLogger(GradleInputs::class.java)

        /** Whether a client that answered with [failure] has no `xtc/makeInputs`. */
        fun runsNoGradle(failure: Throwable): Boolean =
            (failure as? ResponseErrorException)?.responseError?.code == ResponseErrorCode.MethodNotFound.value

        fun failed(
            made: String,
            result: MakeInputsResult?,
        ): String {
            val end = result?.exitCode?.let { "failed with exit code $it" } ?: "did not finish"
            return "Gradle's $made $end, so nothing was compiled" + result?.output?.let { ":\n$it" }.orEmpty()
        }
    }
}
