package org.xvm.lsp.server

import org.gradle.tooling.BuildCancelledException
import org.gradle.tooling.BuildException
import org.gradle.tooling.CancellationTokenSource
import org.gradle.tooling.ConfigurableLauncher
import org.gradle.tooling.GradleConnectionException
import org.gradle.tooling.GradleConnector
import org.gradle.tooling.ProjectConnection
import org.gradle.tooling.events.OperationType
import org.gradle.tooling.events.ProgressListener
import org.gradle.tooling.events.task.TaskStartEvent
import org.slf4j.LoggerFactory
import org.xvm.lsp.gradle.ExportTasks
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ThreadFactory

/** Tasks of the same name of a build tree's builds: [tasks], by their paths, with their builds' directories, and all [builds]. */
internal data class GradleTasks(
    val tasks: Map<String, File>,
    val builds: List<File>,
)

/** Gradle, for the builds that the server needs: [ToolingGradle], or a test's own. */
internal interface Gradle {
    /**
     * Runs [tasks], by their paths, of the build in the directory [root], and says the path of each task as it starts to
     * [started]. The result is the end of what Gradle printed; it fails with a [GradleFailure], and canceling it stops Gradle.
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
     * input and output. It fails with a [GradleFailure]. The end of [stop] asks Gradle to stop, with what its tasks run; the
     * command ends, as canceled, once Gradle has.
     */
    fun command(
        root: File,
        arguments: List<String>,
        console: GradleConsole,
        stop: CompletableFuture<*>,
    ): CompletableFuture<Unit>
}

/** What a Gradle command reads and where it prints. */
internal class GradleConsole(
    val input: InputStream,
    val output: OutputStream,
    val errors: OutputStream,
)

/** A Gradle run that failed, with what went wrong as the message: the end of what Gradle printed, or the reasons of [cause]. */
internal class GradleFailure(
    message: String,
    cause: GradleConnectionException,
) : RuntimeException(message, cause) {
    /** Whether Gradle itself has printed what went wrong, as it does for a build that fails, not for one it cannot run. */
    val printed = cause is BuildException
}

/**
 * Gradle by its Tooling API, in the Gradle daemon that the build's wrapper asks for, which a command line's Gradle with the
 * same Java shares. It runs on the Java that the build or the user's Gradle settings choose, or else on the server's, which
 * is as new as the Ecstasy plugin needs.
 *
 * Gradle looks at the files themselves, not at what its file watching has told it of them: a run may start right after the
 * user saved a file, before the system has said that it changed, and would use the old one. Only a continuous build watches
 * them, as it has to.
 *
 * Each run has a thread of its own from [threads], which ends once Gradle has, also if the run was canceled.
 */
internal class ToolingGradle(
    private val threads: ThreadFactory = Thread.ofVirtual().name("gradle-run").factory(),
) : Gradle {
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
                .addArguments(NO_WATCH)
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
            val found =
                connection
                    .action(ExportTasks(name))
                    .also(prepare)
                    .addArguments(NO_WATCH)
                    .run()
            found.unknown().forEach { (build, reason) ->
                logger.warn(
                    "the Gradle build in {} is taken for one without the Ecstasy plugin, as its tasks cannot be listed: {}",
                    build,
                    reason,
                )
            }
            GradleTasks(found.tasks().mapValues { File(it.value) }, found.builds().map(::File))
        }

    override fun command(
        root: File,
        arguments: List<String>,
        console: GradleConsole,
        stop: CompletableFuture<*>,
    ): CompletableFuture<Unit> {
        val source = GradleConnector.newCancellationTokenSource()
        stop.whenComplete { _, _ -> source.cancel() }
        return connected(root, source) { connection, prepare, _ ->
            connection
                .newBuild()
                .withArguments(arguments)
                .also(prepare)
                .also { if (arguments.none(CONTINUOUS::contains)) it.addArguments(NO_WATCH) }
                .setStandardInput(console.input)
                .setStandardOutput(console.output)
                .setStandardError(console.errors)
                .run()
        }
    }

    /**
     * What [use] has Gradle do with the build in [root], on a thread of its own. [use] gives each launcher to its second
     * parameter, which sets where the output goes and that [stop] cancels it, and has what was printed from its
     * third. Canceling the answer does that too.
     */
    private fun <T> connected(
        root: File,
        stop: CancellationTokenSource = GradleConnector.newCancellationTokenSource(),
        use: (ProjectConnection, (ConfigurableLauncher<*>) -> Unit, () -> String) -> T,
    ): CompletableFuture<T> {
        val result = CompletableFuture<T>()
        result.whenComplete { _, _ -> if (result.isCancelled) stop.cancel() }
        val thread =
            threads.newThread {
                // one stream, so that the end of the output is the end of both
                val output = OutputEnd(KEPT_BYTES)
                val printed = output::text
                try {
                    val value =
                        GradleConnector.newConnector().forProjectDirectory(root).connect().use { connection ->
                            use(
                                connection,
                                {
                                    it
                                        .withCancellationToken(stop.token())
                                        .setStandardOutput(output)
                                        .setStandardError(output)
                                },
                                printed,
                            )
                        }
                    result.complete(value)
                } catch (_: BuildCancelledException) {
                    result.completeExceptionally(CancellationException())
                } catch (e: GradleConnectionException) {
                    result.completeExceptionally(GradleFailure(failure(e, printed()), e))
                } catch (e: Throwable) {
                    // an error too, as whoever waits for the result would wait forever
                    result.completeExceptionally(e)
                }
            }
        thread.start()
        return result
    }

    /** The end of what Gradle printed and, unless that says what went wrong, the reasons of [failure]. */
    private fun failure(
        failure: GradleConnectionException,
        printed: String,
    ): String {
        val end = printed.trim().lines().takeLast(SHOWN_LINES)
        // a failure's message often has its cause's
        val reasons =
            generateSequence<Throwable>(failure) { it.cause }
                .mapNotNull { it.message?.trim() }
                .fold(emptyList<String>()) { said, reason -> if (said.any { reason in it }) said else said + reason }
        return (if (failure is BuildException && printed.isNotBlank()) end else end + reasons)
            .filter { it.isNotEmpty() || printed.isNotBlank() }
            .joinToString("\n")
            .trim()
    }

    private companion object {
        private val logger = LoggerFactory.getLogger(ToolingGradle::class.java)

        const val NO_WATCH = "--no-watch-fs"

        /** The options that make a command's build a continuous one. */
        val CONTINUOUS = setOf("--continuous", "-t")

        /** How much of a failed Gradle's output its failure has. */
        const val SHOWN_LINES = 40

        /** How much of Gradle's output is kept, for a failure and the log: a build may print without end. */
        const val KEPT_BYTES = 256 * 1024
    }
}

/** Keeps the last [limit] bytes written to it, or a few more, and no others. */
internal class OutputEnd(
    private val limit: Int,
) : OutputStream() {
    private val kept = ByteArrayOutputStream()
    private var cut = false

    override fun write(byte: Int) = write(byteArrayOf(byte.toByte()), 0, 1)

    @Synchronized
    override fun write(
        bytes: ByteArray,
        offset: Int,
        length: Int,
    ) {
        kept.write(bytes, offset, length)
        // rarely, as each cut copies what is kept
        if (kept.size() > 2 * limit) {
            val all = kept.toByteArray()
            kept.reset()
            kept.write(all, all.size - limit, limit)
            cut = true
        }
    }

    /** What is kept, from the start of a line where earlier output is gone. */
    @Synchronized
    fun text(): String = kept.toString(Charsets.UTF_8).let { if (cut) it.substringAfter('\n') else it }
}
