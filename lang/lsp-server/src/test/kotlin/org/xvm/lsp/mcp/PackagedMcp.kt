package org.xvm.lsp.mcp

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.assertj.core.api.Assertions.assertThat
import org.xvm.lsp.run.currentJava
import org.xvm.lsp.server.PackagedServer
import org.xvm.testing.awaited
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.LinkedBlockingQueue
import kotlin.io.path.readText

/**
 * The packaged server's MCP mode, which [command] starts, with its standard error in [directory], and a legacy client of
 * it over standard input and output, which has shaken hands.
 */
internal class PackagedMcp(
    directory: Path,
    command: ProcessBuilder,
) : AutoCloseable {
    private val err = directory.resolve("err.txt")
    private val process = command.redirectError(err.toFile()).start()
    private val lines = LinkedBlockingQueue<String>()
    private val input = process.outputStream.bufferedWriter()
    private val seen = mutableListOf<JsonObject>()

    /** How many requests it has made, whose IDs count from 1. */
    var requests = 0
        private set

    /** The server with [arguments], in a JVM of its own with [jvmOptions] and its home in [directory]. */
    constructor(directory: Path, arguments: List<String>, jvmOptions: List<String> = emptyList()) : this(
        directory,
        ProcessBuilder(
            listOf(currentJava(), "-Duser.home=${Files.createDirectory(directory.resolve("home"))}") + jvmOptions +
                listOf("-jar", PackagedServer.jar().toString(), "--mcp") + arguments,
        ),
    )

    init {
        Thread.ofVirtual().start {
            process.inputStream.bufferedReader().forEachLine(lines::add)
            lines.add(END_OF_OUTPUT)
        }
        request("initialize", """{"protocolVersion": "2025-11-25", "capabilities": {}}""")
        send(""""method": "notifications/initialized"""")
    }

    /** The result of a request, once the server sends it, after the messages before it. */
    fun request(
        method: String,
        params: String = "{}",
    ): JsonObject {
        val id = ++requests
        send(""""id": $id, "method": "$method", "params": $params""")
        val answer = checkNotNull(messages().firstOrNull { it["id"]?.asInt == id }) { "No answer to $method: ${err.readText()}" }
        return checkNotNull(answer.getAsJsonObject("result")) { "$method failed: $answer" }
    }

    /** The result of a call of the tool [name]; [meta] is what `params` has beside its name and arguments. */
    fun call(
        name: String,
        arguments: String = "{}",
        meta: String = "",
    ): JsonObject = request("tools/call", """{"name": "$name", "arguments": $arguments$meta}""")

    /** The text of a call of the tool [name] that succeeds. */
    fun text(
        name: String,
        arguments: String = "{}",
    ): String = call(name, arguments).also { assertThat(it["isError"].asBoolean).describedAs("$it").isFalse() }.text()

    /** Ends the input, waits for the server to end with it, and gives every message that it sent. */
    fun end(): List<JsonObject> {
        input.close()
        messages().forEach { _ -> }
        assertThat(process.awaited("the MCP server to end with its input")).isTrue()
        assertThat(process.exitValue()).describedAs(err.readText()).isZero()
        return seen
    }

    /** What the server wrote to standard error so far. */
    fun errors(): String = err.readText()

    override fun close() {
        if (process.isAlive) process.destroyForcibly()
    }

    private fun send(message: String) {
        input.write("""{"jsonrpc": "2.0", $message}""")
        input.newLine()
        input.flush()
    }

    /** The server's next messages, to the end of its output, each a line. */
    private fun messages(): Sequence<JsonObject> =
        generateSequence { lines.awaited("a line of the MCP server's standard output").takeIf { it != END_OF_OUTPUT } }
            .map { line ->
                runCatching { JsonParser.parseString(line).asJsonObject }
                    .getOrElse { throw AssertionError("a line of standard output is not MCP's: $line", it) }
            }.onEach(seen::add)

    private companion object {
        /** What the reader of standard output adds once that output ends. */
        const val END_OF_OUTPUT = "\u0000"
    }
}

/** The text of a tool's result. */
internal fun JsonObject.text(): String =
    getAsJsonArray("content")
        .single()
        .asJsonObject["text"]
        .asString
