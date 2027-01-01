package org.xvm.lsp.server

import org.gradle.tooling.BuildCancelledException
import org.gradle.tooling.GradleConnectionException
import org.gradle.tooling.GradleConnector
import org.gradle.tooling.events.OperationType
import org.gradle.tooling.events.ProgressListener
import org.gradle.tooling.events.task.TaskStartEvent
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CompletableFuture

/** Runs tasks of a Gradle build, [runGradle] but for a test's own. */
internal fun interface GradleRun {
    /**
     * Runs [tasks], by their paths, of the build in the directory [root], and says the path of each task as it starts to
     * [started]. The result is what Gradle printed; it fails with a [GradleFailure], and canceling it stops Gradle.
     */
    fun start(
        root: File,
        tasks: List<String>,
        started: (String) -> Unit,
    ): CompletableFuture<String>
}

/** A Gradle run that failed, with the end of what Gradle printed, which says what went wrong, as the message. */
internal class GradleFailure(
    message: String,
    cause: GradleConnectionException,
) : RuntimeException(message, cause)

/**
 * Runs the tasks by Gradle's Tooling API, in the Gradle daemon that the build's wrapper asks for, which a command line's
 * Gradle with the same Java shares.
 */
internal fun runGradle(
    root: File,
    tasks: List<String>,
    started: (String) -> Unit,
): CompletableFuture<String> {
    val result = CompletableFuture<String>()
    val stop = GradleConnector.newCancellationTokenSource()
    result.whenComplete { _, _ -> if (result.isCancelled) stop.cancel() }
    Thread.ofVirtual().name("gradle-run").start {
        // one stream, so that the end of the output is the end of both
        val printed = ByteArrayOutputStream()
        try {
            GradleConnector.newConnector().forProjectDirectory(root).connect().use { connection ->
                connection
                    .newBuild()
                    .forTasks(*tasks.toTypedArray())
                    .withCancellationToken(stop.token())
                    .setStandardOutput(printed)
                    .setStandardError(printed)
                    .addProgressListener(
                        ProgressListener { event -> (event as? TaskStartEvent)?.let { started(it.descriptor.taskPath) } },
                        OperationType.TASK,
                    ).run()
            }
            result.complete(printed.toString(Charsets.UTF_8))
        } catch (_: BuildCancelledException) {
            result.cancel(false)
        } catch (e: GradleConnectionException) {
            result.completeExceptionally(GradleFailure(failure(e, printed.toString(Charsets.UTF_8)), e))
        } catch (e: RuntimeException) {
            result.completeExceptionally(e)
        }
    }
    return result
}

/** The end of what Gradle printed, or, when it printed nothing, as when it did not start, the reasons of [failure]. */
private fun failure(
    failure: GradleConnectionException,
    printed: String,
): String =
    printed
        .trim()
        .lines()
        .takeLast(SHOWN_LINES)
        .joinToString("\n")
        .ifEmpty { generateSequence<Throwable>(failure) { it.cause }.mapNotNull { it.message }.distinct().joinToString("\n") }

/** How much of a failed Gradle's output its failure has. */
private const val SHOWN_LINES = 40
