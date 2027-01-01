package org.xtclang.idea.run

import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.openapi.vfs.encoding.EncodingManager
import org.xvm.lsp.protocol.RunGradleParams
import org.xvm.lsp.protocol.RunInputParams
import org.xvm.lsp.protocol.RunParams
import org.xvm.lsp.protocol.StopRunParams
import org.xvm.lsp.protocol.TestEvent
import org.xvm.lsp.protocol.XtcServerProtocol
import org.xvm.lsp.protocol.unwrapped
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.charset.Charset
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * A run of the language server's as a process: its output and its exit arrive as notifications for the run ID chosen
 * here. Stop asks the server to stop the run, which still reports the exit, once; a stop before the request is sent is
 * asked of the server as soon as it is. Lines typed into the console go to the program, also before it starts; Send EOF
 * ends its input.
 */
internal abstract class ServerRunProcessHandler(
    private val sessions: EmbeddedRunSessions,
    private val server: () -> CompletableFuture<XtcServerProtocol>,
    /** The console writes typed input in its configured encoding. */
    private val consoleCharset: () -> Charset,
) : ProcessHandler(),
    EmbeddedRunSessions.Session {
    /** Says what runs, before it starts. */
    protected abstract fun introduce()

    /** Asks [server] for the run [runId]; answers with why nothing runs, or null. */
    protected abstract fun request(
        server: XtcServerProtocol,
        runId: String,
    ): CompletableFuture<String?>

    private val runId = UUID.randomUUID().toString()
    private val connection = AtomicReference<XtcServerProtocol?>()
    private val stopping = AtomicBoolean()
    private val finished = AtomicBoolean()

    /** Whether the server was asked to stop the run, which it is once. */
    private val stopAsked = AtomicBoolean()

    /** Completes once the run request is sent, so no input can reach the server before its run. */
    private val runRequested = CompletableFuture<XtcServerProtocol>()
    private val inputLock = Any()
    private var inputs: CompletableFuture<*> = runRequested
    private val input by lazy { RunConsoleInput(consoleCharset(), ::sendInput) }

    init {
        addProcessListener(
            object : ProcessListener {
                override fun startNotified(event: ProcessEvent) = begin()
            },
        )
    }

    private fun begin() {
        // registered before the request, because output can arrive before the response
        sessions.register(runId, this)
        introduce()
        server()
            .thenCompose { connected ->
                connection.set(connected)
                // stopped while connecting: never start the run
                if (finished.get()) {
                    CompletableFuture.completedFuture(null)
                } else {
                    request(connected, runId).also {
                        runRequested.complete(connected)
                        // stopped while the request went out
                        if (stopping.get()) stop()
                    }
                }
            }.whenComplete { reason: String?, failure ->
                (failure?.let { "Run failed: ${it.unwrapped().message}" } ?: reason)?.let { exited(null, it) }
            }
    }

    override fun output(
        text: String,
        error: Boolean,
    ) {
        notifyTextAvailable(text, if (error) ProcessOutputTypes.STDERR else ProcessOutputTypes.STDOUT)
    }

    /** A test event goes to the test console as its line, among the output it came with ([XtcTestEventsConverter]). */
    override fun tested(event: TestEvent) {
        notifyTextAvailable(event.line(), ProcessOutputTypes.STDOUT)
    }

    override fun exited(
        exitCode: Long?,
        error: String?,
    ) {
        if (finished.compareAndSet(false, true)) {
            sessions.remove(runId)
            error?.let { notifyTextAvailable("\n$it\n", ProcessOutputTypes.STDERR) }
            notifyProcessTerminated(exitCode?.toInt() ?: 1)
        }
    }

    /** Without a connection or an active run there is nothing left to wait for. */
    private fun stop() {
        if (!stopAsked.compareAndSet(false, true)) return
        val connected = connection.get() ?: return exited(null, "Stopped.")
        connected
            .stopRun(StopRunParams(runId))
            .whenComplete { active, failure -> if (failure != null || active != true) exited(null, "Stopped.") }
    }

    /** A stop while the run request is about to go out waits for it, which then stops the run ([begin]). */
    override fun destroyProcessImpl() {
        stopping.set(true)
        if (runRequested.isDone || connection.get() == null) stop()
    }

    /** The run continues in the server; this console just stops following it. */
    override fun detachProcessImpl() {
        if (finished.compareAndSet(false, true)) {
            sessions.remove(runId)
            notifyProcessDetached()
        }
    }

    override fun detachIsDefault() = false

    override fun getProcessInput(): OutputStream = input

    /** Sends in order, after the run request; a run that is already over just answers false. */
    private fun sendInput(
        text: String?,
        end: Boolean,
    ) {
        synchronized(inputLock) {
            inputs =
                inputs
                    .handle { _, _ -> null }
                    .thenCompose { runRequested }
                    .thenCompose { server -> server.runInput(RunInputParams(runId, text, end)) }
        }
    }

    /** Shows a [line] that is the run's, not the program's. */
    protected fun system(line: String) = notifyTextAvailable("$line\n", ProcessOutputTypes.SYSTEM)
}

/**
 * An embedded run as a process: the language server builds the module and runs it in its execution worker. From the run
 * request on, the server holds the run, and a stop during the build cancels the build, after which the run exits as
 * stopped before its program started.
 */
internal class EmbeddedRunProcessHandler(
    sessions: EmbeddedRunSessions,
    server: () -> CompletableFuture<XtcServerProtocol>,
    private val request: RunParams,
    private val label: String,
    /** Shown after the first line, e.g. that the project's Gradle settings do not apply. */
    private val notice: String? = null,
    consoleCharset: () -> Charset = { EncodingManager.getInstance().defaultConsoleEncoding },
) : ServerRunProcessHandler(sessions, server, consoleCharset) {
    override fun introduce() {
        system("Building and running $label with the embedded compiler...")
        notice?.let(::system)
    }

    override fun request(
        server: XtcServerProtocol,
        runId: String,
    ): CompletableFuture<String?> =
        server.run(request.copy(runId = runId)).thenApply { response ->
            if (response.runId == null) {
                response.build.summary().forEach(::system)
                "Build failed; nothing was run."
            } else {
                null
            }
        }
}

/** A run of Gradle as a process: the language server runs it ([request]), and it ends once Gradle has. */
internal class GradleRunProcessHandler(
    sessions: EmbeddedRunSessions,
    server: () -> CompletableFuture<XtcServerProtocol>,
    private val request: RunGradleParams,
    consoleCharset: () -> Charset = { EncodingManager.getInstance().defaultConsoleEncoding },
) : ServerRunProcessHandler(sessions, server, consoleCharset) {
    override fun introduce() = system("gradle ${request.arguments.joinToString(" ")}")

    override fun request(
        server: XtcServerProtocol,
        runId: String,
    ): CompletableFuture<String?> = server.runGradle(request.copy(runId = runId)).thenApply { null }
}

/**
 * The run console's input. IntelliJ writes each line the user enters, line end included, and closes the
 * stream for Send EOF. Complete lines are forwarded as they arrive; the end of input follows any rest.
 */
internal class RunConsoleInput(
    private val charset: Charset,
    private val send: (text: String?, end: Boolean) -> Unit,
) : OutputStream() {
    private val pending = ByteArrayOutputStream()
    private var closed = false

    @Synchronized
    override fun write(byte: Int) {
        if (closed) return
        pending.write(byte)
        if (byte == '\n'.code) {
            send(pending.toString(charset), false)
            pending.reset()
        }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        send(pending.takeIf { it.size() > 0 }?.toString(charset), true)
        pending.reset()
    }
}
