package org.xvm.lsp.server

import org.eclipse.lsp4j.services.LanguageClient
import org.xvm.lsp.adapter.xdk.requestFailed
import org.xvm.lsp.protocol.RunExitedParams
import org.xvm.lsp.protocol.RunGradleParams
import org.xvm.lsp.protocol.RunInputParams
import org.xvm.lsp.protocol.RunOutputParams
import org.xvm.lsp.protocol.StopRunParams
import org.xvm.lsp.protocol.XtcClientProtocol
import org.xvm.lsp.protocol.unwrapped
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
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
    /** A command, from the client's request to its end, and what the client types to it. */
    private class Command {
        val input = TypedInput()
        private var run: CompletableFuture<Unit>? = null
        private var stopped = false

        /** Runs [gradle] and answers with its run, unless a stop came first. */
        @Synchronized
        fun run(gradle: () -> CompletableFuture<Unit>): CompletableFuture<Unit>? {
            if (!stopped) run = gradle()
            return run
        }

        @Synchronized
        fun stop() {
            stopped = true
            run?.cancel(true)
        }
    }

    private val commands = ConcurrentHashMap<String, Command>()

    /** Starts the command once the client says that the user trusts its build; else it exits, saying so. */
    fun start(params: RunGradleParams): CompletableFuture<Void> {
        val command = Command()
        if (commands.putIfAbsent(params.runId, command) != null) {
            return CompletableFuture.failedFuture(requestFailed("The run ${params.runId} is already running"))
        }
        gradle.allowed(params.root).whenComplete { allowed, failure ->
            when {
                failure != null -> exited(params.runId, 1, failure.unwrapped().message)
                allowed -> run(params, command)
                else -> exited(params.runId, 1, "Trust this project to run its Gradle build")
            }
        }
        return CompletableFuture.completedFuture(null)
    }

    private fun run(
        params: RunGradleParams,
        command: Command,
    ) {
        val output = ClientOutput(params.runId, error = false)
        val errors = ClientOutput(params.runId, error = true)
        val console = GradleConsole(command.input, output, errors)
        val run = command.run { gradle.command(File(URI(params.root)), params.arguments, console) } ?: return exited(params.runId, 1)
        run.whenComplete { _, failure ->
            command.input.end()
            // a command that failed has printed why, but for one that Gradle did not start
            val silent = failure?.takeUnless { run.isCancelled || output.printed || errors.printed }
            exited(params.runId, if (failure == null) 0 else 1, silent?.message)
        }
    }

    private fun exited(
        runId: String,
        exitCode: Long,
        error: String? = null,
    ) {
        commands -= runId
        (client() as? XtcClientProtocol)?.runExited(RunExitedParams(runId, exitCode, error))
    }

    /** Stops the command, with the programs that it runs, which then exits once they have ended; false for no such command. */
    fun stop(params: StopRunParams): Boolean = params.runId?.let(commands::get)?.stop() != null

    /** Gives the command what the client types; false when it is none of the running ones. */
    fun input(params: RunInputParams): Boolean {
        val input = params.runId?.let(commands::get)?.input ?: return false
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

        @Volatile var printed = false
            private set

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
            printed = true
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
