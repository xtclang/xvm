package org.xvm.lsp.server

import org.gradle.tooling.BuildCancelledException
import org.gradle.tooling.CancellationTokenSource
import org.gradle.tooling.ConfigurableLauncher
import org.gradle.tooling.GradleConnectionException
import org.gradle.tooling.GradleConnector
import org.gradle.tooling.ProjectConnection
import org.gradle.tooling.events.OperationType
import org.gradle.tooling.events.ProgressListener
import org.gradle.tooling.events.task.TaskStartEvent
import org.xvm.lsp.gradle.ExportTasks
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture

/** Tasks of the same name of a build tree's builds: [tasks], by their paths, with their builds' directories, and all [builds]. */
internal data class GradleTasks(
    val tasks: Map<String, File>,
    val builds: List<File>,
)

/** Gradle, for the builds that the server needs: [ToolingGradle], or a test's own. */
internal interface Gradle {
    /**
     * Runs [tasks], by their paths, of the build in the directory [root], and says the path of each task as it starts to
     * [started]. The result is what Gradle printed; it fails with a [GradleFailure], and canceling it stops Gradle.
     */
    fun run(
        root: File,
        tasks: List<String>,
        started: (String) -> Unit,
    ): CompletableFuture<String>

    /** The tasks named [name] of the root projects of the build in [root] and of the builds that it includes. */
    fun find(
        root: File,
        name: String,
    ): CompletableFuture<GradleTasks>

    /**
     * Runs Gradle with the [arguments] of a command line, tasks and options, for the build in [root], with [console] as its
     * input and output. It fails with a [GradleFailure]. Canceling it asks Gradle to stop, with what its tasks run; it ends,
     * as canceled, once Gradle has.
     */
    fun command(
        root: File,
        arguments: List<String>,
        console: GradleConsole,
    ): CompletableFuture<Unit>
}

/** What a Gradle command reads and where it prints. */
internal class GradleConsole(
    val input: InputStream,
    val output: OutputStream,
    val errors: OutputStream,
)

/** A Gradle run that failed, with the end of what Gradle printed, which says what went wrong, as the message. */
internal class GradleFailure(
    message: String,
    cause: GradleConnectionException,
) : RuntimeException(message, cause)

/**
 * Gradle by its Tooling API, in the Gradle daemon that the build's wrapper asks for, which a command line's Gradle with the
 * same Java shares.
 */
internal object ToolingGradle : Gradle {
    override fun run(
        root: File,
        tasks: List<String>,
        started: (String) -> Unit,
    ): CompletableFuture<String> =
        connected(root) { connection, prepare, printed ->
            connection
                .newBuild()
                .forTasks(*tasks.toTypedArray())
                .also(prepare)
                .addProgressListener(
                    ProgressListener { event -> (event as? TaskStartEvent)?.let { started(it.descriptor.taskPath) } },
                    OperationType.TASK,
                ).run()
            printed()
        }

    override fun find(
        root: File,
        name: String,
    ): CompletableFuture<GradleTasks> =
        connected(root) { connection, prepare, _ ->
            val found = connection.action(ExportTasks(name)).also(prepare).run()
            GradleTasks(found.tasks().mapValues { File(it.value) }, found.builds().map(::File))
        }

    override fun command(
        root: File,
        arguments: List<String>,
        console: GradleConsole,
    ): CompletableFuture<Unit> {
        val stop = GradleConnector.newCancellationTokenSource()
        return connected(root, stop, EndsWithGradle(stop)) { connection, prepare, _ ->
            connection
                .newBuild()
                .also(prepare)
                .withArguments(arguments)
                .setStandardInput(console.input)
                .setStandardOutput(console.output)
                .setStandardError(console.errors)
                .run()
        }
    }

    /** A run that a cancel only asks to [stop], so that it ends when Gradle does. */
    private class EndsWithGradle(
        private val stop: CancellationTokenSource,
    ) : CompletableFuture<Unit>() {
        override fun cancel(mayInterruptIfRunning: Boolean): Boolean {
            stop.cancel()
            return !isDone
        }
    }

    /**
     * What [use] has Gradle do with the build in [root], on a thread of its own. [use] gives each launcher to its second
     * parameter, which sets where the output goes and that [stop] cancels it, and has what was printed from its third. The
     * answer is [result].
     */
    private fun <T> connected(
        root: File,
        stop: CancellationTokenSource = GradleConnector.newCancellationTokenSource(),
        result: CompletableFuture<T> = CompletableFuture(),
        use: (ProjectConnection, (ConfigurableLauncher<*>) -> Unit, () -> String) -> T,
    ): CompletableFuture<T> {
        result.whenComplete { _, _ -> if (result.isCancelled) stop.cancel() }
        Thread.ofVirtual().name("gradle-run").start {
            // one stream, so that the end of the output is the end of both
            val output = ByteArrayOutputStream()
            val printed = { output.toString(Charsets.UTF_8) }
            try {
                val value =
                    GradleConnector.newConnector().forProjectDirectory(root).connect().use { connection ->
                        use(
                            connection,
                            { it.withCancellationToken(stop.token()).setStandardOutput(output).setStandardError(output) },
                            printed,
                        )
                    }
                result.complete(value)
            } catch (_: BuildCancelledException) {
                result.completeExceptionally(CancellationException())
            } catch (e: GradleConnectionException) {
                result.completeExceptionally(GradleFailure(failure(e, printed()), e))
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
}
