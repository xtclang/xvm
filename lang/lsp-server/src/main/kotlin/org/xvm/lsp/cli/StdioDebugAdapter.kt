package org.xvm.lsp.cli

import org.slf4j.LoggerFactory
import org.xvm.debug.DebugRuns
import org.xvm.debug.DebugStream
import org.xvm.debug.XtcDebugServer
import org.xvm.lsp.server.DebugSessions
import org.xvm.lsp.server.EmbeddedRuns
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.MILLISECONDS
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The debug adapter's stdio mode, `java -jar lsp-server-<version>-all.jar --dap [<folder>...]`: one Debug Adapter
 * Protocol session over standard input and output, for a DAP client that has no language server to carry it. It is the
 * session that the language server carries in its `xtc/debugMessage` notifications, with the same runs
 * ([EmbeddedRuns]); only the transport differs ([DebugStream]).
 *
 * It only attaches, to a program that the launcher runs with `--debug listen:<host>:<port>`. A launch builds its module
 * with the language server's compiler, from the source graph of the editor's workspace and the Gradle build model that
 * the editor applies, which this mode has none of, so it answers a launch with [ATTACH_ONLY]. The debugger finds the
 * sources of the program's modules under the folders given, the working directory when none is, as a session finds
 * them in the workspace's folders. Standard output carries DAP alone: logging goes to standard error and the server
 * log, and whatever else prints there goes to standard error too.
 *
 * Answers the exit code once the session ends, as standard input ends or once `disconnect` has its answer: 0, or 2 for
 * a folder that is not one, for input that cannot be read, is not framed as DAP says or is not DAP, and for output that
 * cannot be written, which the first line on standard error says.
 */
internal fun debugAdapter(args: List<String>): Int {
    // before anything prints: what prints to standard output goes to standard error, and DAP alone to standard output,
    // through a stream that fails to write as System.out's PrintStream does not
    val protocol = FileOutputStream(FileDescriptor.out)
    System.setOut(System.err)
    return try {
        val folders = args.ifEmpty { listOf(".") }.map { File(it).canonicalFile }
        val missing = folders.filterNot(File::isDirectory)
        if (missing.isNotEmpty()) {
            2.also {
                System.err.println(
                    "Not a folder: ${missing.joinToString(" ")}\nUsage: java -jar lsp-server-<version>-all.jar --dap [<folder>...]",
                )
            }
        } else {
            logger.info("debug adapter over standard input and output, with the sources under {}", folders)
            EmbeddedRuns(adapter = null, client = { null }, folders = { folders }).use { runs ->
                serveDebugAdapter(runs, System.`in`, protocol)
            }
            0
        }
    } catch (failure: IOException) {
        2.also { System.err.println("The debug adapter stops: ${failure.message ?: failure}") }
    }
}

/**
 * Serves one debug session over [input] and [output] in DAP's framing, with [runs], until [input] ends or the client
 * disconnects: its messages are handled in order on a thread of their own, as the language server's sessions have
 * them, and those read by then get their answers, within [answerLimit] ([DebugStream.serve]), and send their last
 * events, within [eventsLimit], before the session ends; after that nothing goes out ([DebugStream.end]), so that the
 * output never ends inside a message. A launch is refused ([ATTACH_ONLY]); the program that the session attached to runs
 * on once it ends.
 */
internal fun serveDebugAdapter(
    runs: EmbeddedRuns,
    input: InputStream,
    output: OutputStream,
    answerLimit: Duration = DebugStream.ANSWER_LIMIT,
    eventsLimit: Duration = EVENTS_LIMIT,
) {
    val messages = Executors.newSingleThreadExecutor { task -> Thread(task, "xtc-debug-stdio").apply { isDaemon = true } }
    val attachOnly =
        object : DebugRuns by DebugSessions.Launches(runs, SESSION) {
            override val launchRefusal = ATTACH_ONLY
        }
    val server = XtcDebugServer(attachOnly, messages)
    val stream = DebugStream(input, output, answerLimit)
    try {
        stream.serve(server, messages)
    } finally {
        try {
            // the events that answered requests send after their answers, as `initialize` sends `initialized`, go out first
            messages.shutdown()
            if (!messages.awaitTermination(eventsLimit.inWholeMilliseconds, MILLISECONDS)) {
                logger.warn("the debug session's last events took over {}", eventsLimit)
            }
            server.close()
        } finally {
            // the program's later events, from its connection's thread, as its detach's `terminated`, are not sent
            stream.end(eventsLimit)
        }
    }
}

/** Why the stdio mode answers a launch with an error. */
internal const val ATTACH_ONLY: String =
    "The debug adapter's stdio mode only attaches: a launch needs the language server's workspace and build. Run the " +
        "program with --debug listen:<host>:<port>, such as `xtc run --debug listen:127.0.0.1:5005,suspend <module>`, " +
        "and attach to its port."

/** The session's name in the log, as the language server's sessions have their IDs. */
private const val SESSION = "stdio"

/** How long the session's last events may take to go out once it has ended. */
private val EVENTS_LIMIT = 10.seconds

private val logger = LoggerFactory.getLogger("org.xvm.lsp.cli.StdioDebugAdapter")
