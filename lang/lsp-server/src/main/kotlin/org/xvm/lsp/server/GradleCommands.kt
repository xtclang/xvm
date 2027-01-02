package org.xvm.lsp.server

import org.eclipse.lsp4j.services.LanguageClient
import org.xvm.lsp.adapter.composeCancellable
import org.xvm.lsp.adapter.xdk.requestFailed
import org.xvm.lsp.protocol.RunExitedParams
import org.xvm.lsp.protocol.RunGradleParams
import org.xvm.lsp.protocol.RunInputParams
import org.xvm.lsp.protocol.RunOutputParams
import org.xvm.lsp.protocol.StopRunParams
import org.xvm.lsp.protocol.XtcClientProtocol
import org.xvm.lsp.protocol.unwrapped
import org.xvm.lsp.run.RunWorker
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue

/**
 * The client's own Gradle commands (`xtc/runGradle`), such as a build, a test run or a program's run in Gradle mode, by the
 * run IDs that the client gives them. Each has the client as its console.
 */
internal class GradleCommands(
    private val gradle: GradleRuns,
    private val client: () -> LanguageClient?,
) {
    /** A command, from the client's request to its end: what the client types to it, and its [stop], once it asks for that. */
    private class Command {
        val input = TypedInput()
        val stop = CompletableFuture<Unit>()
    }

    private val commands = ConcurrentHashMap<String, Command>()

    /** The commands that the client was asked to start and has not yet, which hold what is typed until it does. */
    private val expected = ConcurrentHashMap<String, Command>()

    /**
     * Takes input for the command [runId] from now on, until it starts and ends. To be called before the client is asked to
     * start it; the answer is to be called once the client has ended the task that starts it, which then starts no more.
     */
    fun expect(runId: String): () -> Unit {
        expected[runId] = Command()
        return { expected -= runId }
    }

    /** Starts the command once the client says that the user trusts its build; else it exits, saying so. */
    fun start(params: RunGradleParams): CompletableFuture<Void> {
        val command = expected[params.runId] ?: Command()
        if (commands.putIfAbsent(params.runId, command) != null) {
            return CompletableFuture.failedFuture(requestFailed("The run ${params.runId} is already running"))
        }
        expected -= params.runId
        val output = ClientOutput(params.runId, error = false)
        val errors = ClientOutput(params.runId, error = true)
        val trusted = gradle.trusted(params.root)
        // the client may take long to answer, as it may ask the user
        command.stop.whenComplete { _, _ -> trusted.cancel(true) }
        trusted
            .composeCancellable { build ->
                // a stop that came first has nothing to stop
                if (command.stop.isDone) throw CancellationException()
                build.command(params.arguments, GradleConsole(command.input, output, errors), command.stop)
            }.whenComplete { _, failure ->
                command.input.end()
                val reason = failure?.unwrapped()
                val exitCode =
                    when (reason) {
                        null -> 0
                        is CancellationException -> RunWorker.STOPPED
                        else -> 1
                    }
                exited(params.runId, exitCode, reason?.let(::reason))
            }
        return CompletableFuture.completedFuture(null)
    }

    /** What to tell of a command that ended with [failure]: nothing of a stop, nor of what Gradle has printed itself. */
    private fun reason(failure: Throwable): String? =
        failure.takeUnless { it is CancellationException || (it as? GradleFailure)?.printed == true }?.let { it.message ?: it.toString() }

    private fun exited(
        runId: String,
        exitCode: Long,
        error: String?,
    ) {
        commands -= runId
        (client() as? XtcClientProtocol)?.runExited(RunExitedParams(runId, exitCode, error))
    }

    /** Stops the command, with the programs that it runs, which then exits once they have ended; false for no such command. */
    fun stop(params: StopRunParams): Boolean {
        val command = params.runId?.let(commands::get) ?: return false
        command.stop.complete(Unit)
        return true
    }

    /** Gives the command what the client types; false when it is none of the running or [expected] ones. */
    fun input(params: RunInputParams): Boolean {
        // in this order, as a command that starts is among the running ones before it is no longer expected
        val input = params.runId?.let { expected[it] ?: commands[it] }?.input ?: return false
        params.text?.let(input::type)
        if (params.end == true) input.end()
        return true
    }

    /** Sends what is printed to it to the client at once, as a prompt ends in no new line. */
    private inner class ClientOutput(
        private val runId: String,
        private val error: Boolean,
    ) : OutputStream() {
        private val decoder =
            Charsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)

        /** The bytes of a character whose end is not printed yet. */
        private var rest = ByteArray(0)

        override fun write(byte: Int) = write(byteArrayOf(byte.toByte()))

        @Synchronized
        override fun write(
            bytes: ByteArray,
            offset: Int,
            length: Int,
        ) {
            val from = ByteBuffer.wrap(rest + bytes.copyOfRange(offset, offset + length))
            val text = CharBuffer.allocate(from.remaining())
            decoder.decode(from, text, false)
            rest = ByteArray(from.remaining()).also(from::get)
            if (text.flip().isEmpty()) return
            (client() as? XtcClientProtocol)?.runOutput(RunOutputParams(runId, text.toString(), error.takeIf { it }))
        }
    }

    /** What the client types, which a reader waits for until it ends. */
    private class TypedInput : InputStream() {
        private val typed = LinkedBlockingQueue<ByteArray>()
        private var current = ByteBuffer.allocate(0)

        fun type(text: String) {
            if (text.isNotEmpty()) typed += text.toByteArray()
        }

        fun end() {
            typed += END
        }

        override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and BYTE }

        override fun read(
            bytes: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            if (length == 0) return 0
            if (!current.hasRemaining()) {
                val next = typed.take()
                if (next === END) {
                    // for the next read, as the end stays
                    typed += END
                    return -1
                }
                current = ByteBuffer.wrap(next)
            }
            return minOf(length, current.remaining()).also { current.get(bytes, offset, it) }
        }

        private companion object {
            val END = ByteArray(0)
            const val BYTE = 0xff
        }
    }
}
