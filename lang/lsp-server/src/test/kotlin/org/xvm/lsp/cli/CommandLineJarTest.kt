package org.xvm.lsp.cli

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.InstanceOfAssertFactories.STRING
import org.eclipse.lsp4j.ClientCapabilities
import org.eclipse.lsp4j.InitializeParams
import org.eclipse.lsp4j.InitializeResult
import org.eclipse.lsp4j.services.LanguageServer
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.xvm.debug.DebugStream
import org.xvm.lsp.McpMode
import org.xvm.lsp.mcp.TOKEN
import org.xvm.lsp.mcp.httpRequest
import org.xvm.lsp.protocol.XtcProtocol
import org.xvm.lsp.run.currentJava
import org.xvm.lsp.run.event
import org.xvm.lsp.run.requestJson
import org.xvm.lsp.run.response
import org.xvm.lsp.server.NoOpLanguageClient
import org.xvm.lsp.server.PackagedServer
import org.xvm.testing.awaited
import java.io.InputStream
import java.net.HttpURLConnection.HTTP_UNAUTHORIZED
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readBytes
import kotlin.io.path.readText

/**
 * The packaged server's command line, each run in a JVM of its own with a home folder of its own: the formatter checks,
 * rewrites and prints a folder's files, with its exit codes, and writes nothing else, no log file either; the debug
 * adapter's stdio mode, `--dap`, puts nothing but DAP's frames on standard output, with any logging configuration,
 * finds its sources in its working directory where it is given no folder, and ends once it has answered `disconnect`,
 * its input still open; it exits with 2 and says why for a folder that is not one, and for input that is not framed as
 * DAP says or is not DAP; the MCP mode, `--mcp`, puts nothing but MCP's lines on standard output, with any logging
 * configuration, answers in both eras, and exits with 0 once its input ends, and with 2 for a folder, a tool group or a
 * port that is none; over HTTP, `--http`, it says its address, and answers requests with its token;
 * `--help` and `-h` print the usage, and `--version` the versions that a client of the server
 * gets, each writing nothing else; and the language server starts with the arguments that a client adds, such as
 * `--stdio`, and with others, which it warns of.
 */
@Tag("compiler-stdio")
class CommandLineJarTest {
    @TempDir lateinit var directory: Path

    private val jar = PackagedServer.jar().toString()

    @Test
    fun `the formatter checks, rewrites and prints a folder's files in UTF-8, and writes nothing else`() {
        val home = Files.createDirectory(directory.resolve("home"))
        val sources = Files.createDirectory(directory.resolve("sources"))
        Files.writeString(sources.resolve(".editorconfig"), "root = true\n")
        val file = Files.writeString(sources.resolve("Demo.x"), "module Demo {\nvoid run() {} // Grüße ✓\n}")
        val formatted = "module Demo {\n    void run() {} // Grüße ✓\n}\n"

        // a platform encoding that has none of the file's own characters
        fun format(vararg args: String) =
            outcome(currentJava(), "-Duser.home=$home", "-Dstdout.encoding=US-ASCII", "-cp", jar, "org.xvm.lsp.cli.XtcFormatter", *args)
        assertThat(format("--check", "$sources")).isEqualTo(Outcome(1, "$file$EOL", ""))
        assertThat(format("--write", "$sources")).isEqualTo(Outcome(0, "$file$EOL", ""))
        assertThat(file.readText()).isEqualTo(formatted)
        assertThat(format("--check", "$sources")).isEqualTo(Outcome(0, "", ""))
        assertThat(format("$file")).isEqualTo(Outcome(0, formatted, ""))
        assertThat(home.listDirectoryEntries()).isEmpty()
    }

    @ParameterizedTest(name = "{displayName} [{index}] logging to standard output: {0}")
    @ValueSource(booleans = [true, false])
    fun `the debug adapter's stdio mode puts only DAP's frames on standard output, and ends once it has answered disconnect`(
        loggingToStdout: Boolean,
    ) {
        val home = Files.createDirectory(directory.resolve("home"))
        val out = directory.resolve("out.bin")
        val err = directory.resolve("err.txt")
        // no folder: the working directory has the sources
        val process =
            ProcessBuilder(listOf(currentJava()) + options(home, loggingToStdout) + listOf("-jar", jar, "--dap"))
                .directory(directory.toFile())
                .redirectOutput(out.toFile())
                .redirectError(err.toFile())
                .start()
        try {
            val requests = DebugStream(InputStream.nullInputStream(), process.outputStream)
            requests.write(requestJson(1, "initialize", """{"adapterID": "xtc"}"""))
            requests.write(requestJson(2, "disconnect", null))
            // the input stays open: the adapter ends on its own once it has answered disconnect
            assertThat(process.awaited("the debug adapter to end after disconnect, its input still open")).isTrue()
        } finally {
            if (process.isAlive) process.destroyForcibly()
            process.outputStream.close()
        }
        assertThat(process.exitValue()).describedAs(err.readText()).isZero()
        val messages = frames(out.readBytes())
        assertThat(messages.mapNotNull { it.response }).containsExactly("initialize", "disconnect")
        assertThat(messages.filter { it.response != null }.map { it["success"].asBoolean }).containsOnly(true)
        assertThat(messages.mapNotNull { it.event }).containsExactly("initialized")
        if (loggingToStdout) {
            assertThat(err.readText()).contains("with the sources under [${directory.toFile().canonicalFile}]")
        } else {
            assertThat(err.readText()).isEmpty()
        }
    }

    @Test
    fun `the debug adapter's stdio mode exits with 2 for a folder that is not one, for unframed input, and for a message not DAP`() {
        val home = Files.createDirectory(directory.resolve("home"))
        val absent = directory.resolve("absent")
        val folder = outcome(currentJava(), "-Duser.home=$home", "-jar", jar, "--dap", "$absent")
        assertThat(folder.code).isEqualTo(2)
        assertThat(folder.out).isEmpty()
        assertThat(folder.err).startsWith("Not a folder: ${absent.toFile().canonicalFile}$EOL")

        fun stops(input: String): String {
            val file = Files.writeString(directory.resolve("input.txt"), input)
            val stopped = outcome(currentJava(), "-Duser.home=$home", "-jar", jar, "--dap", "$directory", input = file)
            assertThat(stopped.code).isEqualTo(2)
            assertThat(stopped.out).isEmpty()
            return stopped.err
        }
        assertThat(stops("Content-Type: text/plain\r\n\r\n{}"))
            .isEqualTo("The debug adapter stops: A message has no Content-Length header: [Content-Type: text/plain]$EOL")
        assertThat(stops("Content-Length: 2\r\n\r\n{}"))
            .isEqualTo("The debug adapter stops: A message is not DAP: Unable to identify the input message. Missing 'type' field.$EOL")
    }

    @McpMode
    @ParameterizedTest(name = "{displayName} [{index}] logging to standard output: {0}")
    @ValueSource(booleans = [true, false])
    fun `the MCP mode puts only MCP's lines on standard output, answers in both eras, and exits with 0 once its input ends`(
        loggingToStdout: Boolean,
    ) {
        val home = Files.createDirectory(directory.resolve("home"))
        val err = directory.resolve("err.txt")
        Files.writeString(directory.resolve("Broken.x"), "module Broken {\n    Int n = \"text\";\n}\n")
        Files.writeString(
            directory.resolve("Hello.x"),
            "module Hello {\n    void run() {\n        @Inject Console console;\n        console.print(\"hello\");\n    }\n}\n",
        )
        // --tools names the groups that are on: one of the two runs names the debugger's alone, the other has the default
        val debugger = if (loggingToStdout) listOf("--tools=debug") else emptyList()
        val explore =
            if (debugger.isEmpty()) listOf("xtc_hierarchy", "xtc_implementations", "xtc_members", "xtc_inferred_types") else emptyList()
        // and project's, on by default too: the snippet check before the build, the others after the runs
        val snippet = if (debugger.isEmpty()) listOf("xtc_check_snippet") else emptyList()
        val project = if (debugger.isEmpty()) listOf("xtc_new_project", "xtc_disassemble") else emptyList()
        // no folder: the working directory is the workspace
        val process =
            ProcessBuilder(listOf(currentJava()) + options(home, loggingToStdout) + listOf("-jar", jar, "--mcp") + debugger)
                .directory(directory.toFile())
                .redirectError(err.toFile())
                .start()
        val messages =
            try {
                val answers = listOf(CHECK, RUN).associateWith { CompletableFuture<Unit>() }
                val read =
                    CompletableFuture.supplyAsync({
                        process.inputStream
                            .bufferedReader()
                            .lineSequence()
                            .map { JsonParser.parseString(it).asJsonObject }
                            .onEach { answers[it["id"].asInt]?.complete(Unit) }
                            .toList()
                    }) { Thread.ofVirtual().start(it) }
                process.outputStream.write(MCP_SESSION.toByteArray())
                process.outputStream.flush()
                // the input ends once the tools, which compile the folder and run a module, have answered, or the server has failed to
                CompletableFuture.anyOf(CompletableFuture.allOf(*answers.values.toTypedArray()), read).awaited("the tools' answers")
                process.outputStream.close()
                assertThat(process.awaited("the MCP server to end with its input")).isTrue()
                read.awaited("the server's output to end")
            } finally {
                if (process.isAlive) process.destroyForcibly()
            }
        assertThat(process.exitValue()).describedAs(err.readText()).isZero()
        // the calls answer in either order; the program prints for its tool, not on the server's standard output
        assertThat(messages.map { it["id"].asInt }).startsWith(1, 2, 3, 4).containsExactlyInAnyOrder(1, 2, 3, 4, CHECK, RUN)
        val results = messages.sortedBy { it["id"].asInt }.map { it["result"].asJsonObject }
        assertThat(results[0]["resultType"].asString).isEqualTo("complete")
        assertThat(results[1]["protocolVersion"].asString).isEqualTo("2025-11-25")
        assertThat(results[2].entrySet()).isEmpty()
        assertThat(results[3].has("resultType")).isFalse()
        assertThat("xtc_debug" in results[1]["instructions"].asString).isEqualTo(debugger.isNotEmpty())
        assertThat("xtc_hierarchy" in results[1]["instructions"].asString).isEqualTo(explore.isNotEmpty())
        assertThat(results[3]["tools"].asJsonArray.map { it.asJsonObject["name"].asString })
            .containsExactly(
                "xtc_status",
                "xtc_diagnostics",
                "xtc_search",
                "xtc_describe",
                "xtc_references",
                "xtc_outline",
                *explore.toTypedArray(),
                "xtc_rename",
                "xtc_fix",
                "xtc_format",
                "xtc_docs",
                *snippet.toTypedArray(),
                "xtc_build",
                "xtc_test",
                "xtc_run",
                *debugger.flatMap { listOf("xtc_debug", "xtc_evaluate") }.toTypedArray(),
                *project.toTypedArray(),
            )

        fun text(result: JsonObject): String =
            result["content"]
                .asJsonArray
                .single()
                .asJsonObject["text"]
                .asString
        assertThat(text(results[5])).isEqualTo("`Hello` ended with the exit code 0.\n\nOutput:\nhello\n")
        assertThat(text(results[4])).startsWith("1 error in 1 file in the workspace, of 2 compiled.\n\nBroken.x\n  2:")
        assertThat(
            err.readText(),
        ).contains("Ecstasy MCP server v", "with the tools of ${if (debugger.isEmpty()) "explore, project" else "debug"}")
        if (loggingToStdout) {
            assertThat(err.readText()).contains("a legacy client, unnamed, starts with 2025-11-25")
        }
    }

    @McpMode
    @ParameterizedTest(name = "{displayName} [{index}] a token in the environment: {0}")
    @ValueSource(booleans = [true, false])
    fun `the MCP mode over HTTP says its address and any token that it makes up, and serves requests with the token`(given: Boolean) {
        val home = Files.createDirectory(directory.resolve("home"))
        val groups = if (given) listOf("--tools=none") else emptyList()
        val process =
            ProcessBuilder(listOf(currentJava(), "-Duser.home=$home", "-jar", jar, "--mcp", "--http=0") + groups + "$directory")
                .apply { if (given) environment()[TOKEN] = "secret" else environment().remove(TOKEN) }
                .redirectOutput(directory.resolve("served.txt").toFile())
                .start()
        // closed once the server has ended, as its close waits for the answers to come
        HttpClient.newHttpClient().use { client ->
            try {
                val address = CompletableFuture<String>()
                Thread.ofVirtual().start {
                    val err =
                        process.errorStream
                            .bufferedReader()
                            .lineSequence()
                            .onEach { if (ADDRESS in it) address.complete(it) }
                            .toList()
                    address.completeExceptionally(AssertionError("the server says no address: $err"))
                }
                val said = address.awaited("the server's address")
                val uri = URI(said.substringAfter(ADDRESS).substringBefore(","))
                assertThat(uri.host).isEqualTo("127.0.0.1")
                val shown = said.substringAfter(", for requests with the header Authorization: Bearer ")
                // a token that the user gave is not printed
                if (given) {
                    assertThat(
                        shown,
                    ).isEqualTo("<$TOKEN>")
                } else {
                    assertThat(shown).matches("[0-9a-f]{64}").isNotEqualTo("0".repeat(64))
                }

                fun list(token: String): HttpResponse<String> =
                    client.sendAsync(httpRequest(uri, token, "tools/list"), HttpResponse.BodyHandlers.ofString()).awaited("the tools")
                assertThat(list("guess").statusCode()).isEqualTo(HTTP_UNAUTHORIZED)
                val tools = list(if (given) "secret" else shown).body()
                assertThat(tools).contains("\"xtc_status\"")
                assertThat("\"xtc_members\"" in tools).isEqualTo(!given)
                assertThat(tools).doesNotContain("\"xtc_debug\"")

                val second = outcome(currentJava(), "-Duser.home=$home", "-jar", jar, "--mcp", "--http=${uri.port}", "$directory")
                assertThat(second.code).isEqualTo(2)
                assertThat(second.err).contains("The MCP server stops: port ${uri.port} can't be served (")
            } finally {
                process.destroyForcibly()
            }
        }
        assertThat(process.awaited("the server to end")).isTrue()
        assertThat(directory.resolve("served.txt").readText()).isEmpty()
    }

    @McpMode
    @Test
    fun `the MCP mode keeps standard output MCP's through a build, a test run, a program that prints and a rename, logging to it too`() {
        val home = Files.createDirectory(directory.resolve("home"))
        val workspace = Files.createDirectory(directory.resolve("workspace"))
        Files.writeString(workspace.resolve("Hello.x"), HELLO)
        Files.writeString(workspace.resolve("Checked.x"), CHECKED)
        val logging = Files.writeString(directory.resolve("logback-stdout.xml"), LOGGING_TO_STDOUT)
        val err = directory.resolve("err.txt")
        val process =
            ProcessBuilder(currentJava(), "-Duser.home=$home", "-Dlogback.configurationFile=$logging", "-jar", jar, "--mcp", "$workspace")
                .redirectError(err.toFile())
                .start()
        val lines = LinkedBlockingQueue<String>()
        Thread.ofVirtual().start {
            process.inputStream.bufferedReader().forEachLine(lines::add)
            lines.add(END_OF_OUTPUT)
        }
        val input = process.outputStream.bufferedWriter()
        val seen = mutableListOf<String>()

        fun next(): String = lines.awaited("a line of the MCP server's standard output").also { seen += it }

        fun message(line: String): JsonObject =
            runCatching { JsonParser.parseString(line).asJsonObject }
                .getOrElse { throw AssertionError("a line of standard output is not MCP's: $line", it) }

        // the answer to the request [id], once the server sends it, after the lines before it
        fun call(
            id: Int,
            method: String,
            params: String,
        ): JsonObject {
            input.write("""{"jsonrpc": "2.0", "id": $id, "method": "$method", "params": $params}""")
            input.newLine()
            input.flush()
            return generateSequence(::next)
                .takeWhile { it != END_OF_OUTPUT }
                .map(::message)
                .first { it["id"]?.asInt == id }
        }

        fun JsonObject.text(): String =
            this["result"]
                .asJsonObject["content"]
                .asJsonArray[0]
                .asJsonObject["text"]
                .asString

        fun tool(
            id: Int,
            name: String,
            arguments: String = "{}",
            meta: String = "",
        ): JsonObject = call(id, "tools/call", """{"name": "$name", "arguments": $arguments$meta}""")

        try {
            call(1, "initialize", """{"protocolVersion": "2025-11-25", "capabilities": {}}""")
            input.write("""{"jsonrpc": "2.0", "method": "notifications/initialized"}""")
            input.newLine()
            assertThat(tool(2, "xtc_build").text()).startsWith("The build succeeded: 2 modules.")
            assertThat(tool(3, "xtc_test").text()).startsWith("Tests of `Checked`: 1 passed, 1 failed, in ")
            assertThat(tool(4, "xtc_run", """{"module": "Hello"}""").text())
                .isEqualTo("`Hello` ended with the exit code 0.\n\nOutput:\nhello from the program\n")
            assertThat(tool(5, "xtc_diagnostics").text()).startsWith("No errors or warnings in the workspace.")
            // a rename opens its document in the language server, compiles, and writes the file
            assertThat(tool(6, "xtc_rename", """{"symbol": "Checked:passes", "newName": "succeeds"}""").text())
                .startsWith("Renamed `Checked:passes` (Checked.x:3) to `succeeds`: changed 1 file.\n")
            assertThat(workspace.resolve("Checked.x")).content().contains("void succeeds() {")
            // a modern request on the legacy client's stream is served as modern
            val modern = tool(7, "xtc_status", meta = """, "_meta": $MODERN_META""")
            assertThat(modern["result"].asJsonObject["resultType"].asString).isEqualTo("complete")
            assertThat(modern.text()).contains("State: ready.")
            input.close()
            generateSequence(::next).takeWhile { it != END_OF_OUTPUT }.forEach { _ -> }
            assertThat(process.awaited("the MCP server to end with its input")).isTrue()
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
        assertThat(process.exitValue()).describedAs(err.readText()).isZero()
        // every line is a JSON-RPC message, of which the program's and the test's prints, and the log, are no part
        val output = seen.filter { it != END_OF_OUTPUT }
        assertThat(output).allSatisfy { line -> assertThat(message(line)["jsonrpc"].asString).describedAs(line).isEqualTo("2.0") }
        assertThat(output.mapNotNull { message(it)["id"]?.asInt }).containsExactly(1, 2, 3, 4, 5, 6, 7)
        assertThat(err.readText()).contains("Ecstasy MCP server v", "the language server is ready over")
    }

    @Test
    fun `the MCP mode exits with 2 for a folder that is not one`() {
        val home = Files.createDirectory(directory.resolve("home"))
        val absent = directory.resolve("absent")
        val folder = outcome(currentJava(), "-Duser.home=$home", "-jar", jar, "--mcp", "$absent")
        assertThat(folder.code).isEqualTo(2)
        assertThat(folder.out).isEmpty()
        assertThat(folder.err).startsWith("Not a folder: ${absent.toFile().canonicalFile}$EOL")
        val group = outcome(currentJava(), "-Duser.home=$home", "-jar", jar, "--mcp", "--tools=debug,everything", "$directory")
        assertThat(group.code).isEqualTo(2)
        assertThat(group.out).isEmpty()
        assertThat(group.err).startsWith("Not an option of the MCP mode, or no tool group's name: --tools=debug,everything$EOL")
        val port = outcome(currentJava(), "-Duser.home=$home", "-jar", jar, "--mcp", "--http=65536", "$directory")
        assertThat(port.code).isEqualTo(2)
        assertThat(port.out).isEmpty()
        assertThat(port.err).startsWith("Not one port: --http=65536$EOL")
        val spaced = mapOf(TOKEN to "secret ")
        val token = outcome(currentJava(), "-Duser.home=$home", "-jar", jar, "--mcp", "--http=0", "$directory", environment = spaced)
        assertThat(token.code).isEqualTo(2)
        assertThat(token.out).isEmpty()
        assertThat(token.err).startsWith("$TOKEN is no token: ").doesNotContain("secret")
    }

    @Test
    fun `help prints the usage, and starts nothing`() {
        val home = Files.createDirectory(directory.resolve("home"))
        val help = outcome(currentJava(), "-Duser.home=$home", "-jar", jar, "--help")
        assertThat(help.code).isZero()
        assertThat(
            help.out,
        ).startsWith(
            "Usage:",
        ).contains("--dap [<folder>...]", "--mcp [--http=<port>] [--tools=<group>,...] [<folder>...]", "org.xvm.lsp.cli.XtcFormatter")
        assertThat(help.err).isEmpty()
        assertThat(outcome(currentJava(), "-Duser.home=$home", "-jar", jar, "-h")).isEqualTo(help)
        assertThat(home.listDirectoryEntries()).isEmpty()
    }

    @Test
    fun `version prints the versions that a client of the server gets, and writes nothing else`() {
        val home = Files.createDirectory(directory.resolve("home"))
        val printed = outcome(currentJava(), "-Duser.home=$home", "-jar", jar, "--version")
        assertThat(printed.code).isZero()
        assertThat(printed.err).isEmpty()
        assertThat(home.listDirectoryEntries()).isEmpty()

        lateinit var result: InitializeResult
        languageServer(onInitialized = { result = it })
        // serverInfo's version adds the bundled XDK's commit, where its build names one
        val version = result.serverInfo.version.substringBefore('+')
        val commit = result.serverInfo.version.substringAfter('+', "?")
        val protocol = (result.capabilities.experimental as JsonObject)[XtcProtocol.CAPABILITY].asInt
        assertThat(printed.out.lines())
            .containsExactly("${result.serverInfo.name} $version", "xdkCommit $commit", "xtcProtocol $protocol", "")
    }

    @Test
    fun `the language server starts with the arguments that a client adds, such as --stdio, and with others, which it warns of`() {
        assertThat(languageServer("--stdio")).doesNotContain("ignoring")
        // as vscode-languageclient adds --stdio after a user's own arguments
        assertThat(languageServer("--log=verbose", "--stdio").lines().filter { "ignoring" in it })
            .singleElement(STRING)
            .endsWith("ignoring the arguments that the server does not take: --log=verbose")
    }

    /**
     * The options of a server with [home] as its user's: with [loggingToStdout], every INFO line to standard output, which
     * the server has go to standard error; or the jar's own logging.
     */
    private fun options(
        home: Path,
        loggingToStdout: Boolean,
    ): List<String> =
        listOf("-Duser.home=$home") +
            if (loggingToStdout) {
                listOf("-Dlogback.configurationFile=${Files.writeString(directory.resolve("logback-stdout.xml"), LOGGING_TO_STDOUT)}")
            } else {
                emptyList()
            }

    /** Runs [command] to its end, with [input] as its standard input, or none. */
    private fun outcome(
        vararg command: String,
        input: Path? = null,
        environment: Map<String, String> = emptyMap(),
    ): Outcome {
        val out = directory.resolve("out.txt")
        val err = directory.resolve("err.txt")
        val process =
            ProcessBuilder(*command)
                .apply { if (input != null) redirectInput(input.toFile()) }
                .apply { environment() += environment }
                .redirectOutput(out.toFile())
                .redirectError(err.toFile())
                .start()
        if (input == null) process.outputStream.close()
        assertThat(process.awaited(command.last())).isTrue()
        return Outcome(process.exitValue(), String(out.readBytes(), Charsets.UTF_8), err.readText())
    }

    /**
     * Starts the language server with [args], has it answer `initialize`, which it hands [onInitialized], shuts it down,
     * and answers its standard error.
     */
    private fun languageServer(
        vararg args: String,
        onInitialized: (InitializeResult) -> Unit = {},
    ): String {
        val home = Files.createDirectories(directory.resolve("home"))
        val err = directory.resolve("server-err.txt")
        PackagedServer(
            LanguageServer::class.java,
            NoOpLanguageClient(),
            err,
            listOf("-Duser.home=$home", "-Dxtc.lsp.adapter=mock"),
            args.toList(),
        ).use { packaged ->
            val server = packaged.server
            val initialized = server.initialize(InitializeParams().apply { capabilities = ClientCapabilities() }).awaited()
            assertThat(initialized.capabilities).isNotNull()
            onInitialized(initialized)
            server.shutdown().awaited()
            server.exit()
            assertThat(packaged.process.awaited("the language server to exit")).isTrue()
            assertThat(packaged.process.exitValue()).isZero()
        }
        return err.readText()
    }

    /**
     * [output] as DAP's messages, read strictly: each one `Content-Length: <n>`, a blank line, and n bytes of JSON, one
     * after another, and nothing else.
     */
    private fun frames(output: ByteArray): List<JsonObject> =
        buildList {
            // a character a byte, so that a frame's length in bytes is its length here
            val text = String(output, Charsets.ISO_8859_1)
            var at = 0
            while (at < text.length) {
                val header = FRAME.matchAt(text, at)
                assertThat(header).describedAs("a DAP frame at byte %d of %s", at, text).isNotNull()
                val start = header!!.range.last + 1
                val end = start + header.groupValues[1].toInt()
                assertThat(end).describedAs("the end of the frame at byte %d of %s", at, text).isLessThanOrEqualTo(text.length)
                val json = String(text.substring(start, end).toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8)
                add(JsonParser.parseString(json).asJsonObject)
                at = end
            }
        }

    private companion object {
        /** What comes before the address of the MCP server over HTTP. */
        const val ADDRESS = "Ecstasy MCP server at "

        /** A frame's header, as the adapter writes it. */
        val FRAME = Regex("Content-Length: (\\d+)\r\n\r\n")

        /** A modern `server/discover`, then a legacy client's handshake, `ping` and `tools/list`, one message a line. */
        val MCP_SESSION =
            listOf(
                """{"jsonrpc": "2.0", "id": 1, "method": "server/discover", "params": {"_meta": """ +
                    """{"io.modelcontextprotocol/protocolVersion": "2026-07-28", "io.modelcontextprotocol/clientCapabilities": {}}}}""",
                """{"jsonrpc": "2.0", "id": 2, "method": "initialize", "params": {"protocolVersion": "2025-11-25", "capabilities": {}}}""",
                """{"jsonrpc": "2.0", "method": "notifications/initialized"}""",
                """{"jsonrpc": "2.0", "id": 3, "method": "ping"}""",
                """{"jsonrpc": "2.0", "id": 4, "method": "tools/list"}""",
            ).joinToString("\n", postfix = "\n")

        /** What the reader of the MCP server's standard output adds once that output ends. */
        const val END_OF_OUTPUT = "\u0000"

        /** A modern request's `_meta`: the revision and the client's capabilities. */
        const val MODERN_META =
            """{"io.modelcontextprotocol/protocolVersion": "2026-07-28", "io.modelcontextprotocol/clientCapabilities": {}}"""

        /** A program that prints. */
        val HELLO =
            """
            module Hello {
                void run() {
                    @Inject Console console;
                    console.print("hello from the program");
                }
            }
            """.trimIndent() + "\n"

        /** A module with a test that prints and passes, and one that fails. */
        val CHECKED =
            """
            module Checked {
                @Test
                void passes() {
                    @Inject Console console;
                    console.print("printed by a test");
                }

                @Test
                void fails() {
                    Int n = 1;
                    assert n + n == 3 as "one and one are not three";
                }
            }
            """.trimIndent() + "\n"

        /** A logback configuration that logs every INFO line to standard output. */
        val LOGGING_TO_STDOUT =
            """
            <configuration>
                <statusListener class="ch.qos.logback.core.status.NopStatusListener"/>
                <appender name="OUT" class="ch.qos.logback.core.ConsoleAppender">
                    <encoder><pattern>%msg%n</pattern></encoder>
                </appender>
                <root level="INFO"><appender-ref ref="OUT"/></root>
            </configuration>
            """.trimIndent()

        /** The IDs of the last requests of [MCP_SESSION], calls of tools: one that compiles, and one that runs a program that prints. */
        const val CHECK = 5
        const val RUN = 6

        /** A modern `server/discover`, then a legacy client's handshake, `ping`, `tools/list` and two calls, one message a line. */
        val MCP_SESSION =
            listOf(
                """{"jsonrpc": "2.0", "id": 1, "method": "server/discover", "params": {"_meta": """ +
                    """{"io.modelcontextprotocol/protocolVersion": "2026-07-28", "io.modelcontextprotocol/clientCapabilities": {}}}}""",
                """{"jsonrpc": "2.0", "id": 2, "method": "initialize", "params": {"protocolVersion": "2025-11-25", "capabilities": {}}}""",
                """{"jsonrpc": "2.0", "method": "notifications/initialized"}""",
                """{"jsonrpc": "2.0", "id": 3, "method": "ping"}""",
                """{"jsonrpc": "2.0", "id": 4, "method": "tools/list"}""",
                """{"jsonrpc": "2.0", "id": $CHECK, "method": "tools/call", "params": {"name": "xtc_diagnostics"}}""",
                """{"jsonrpc": "2.0", "id": $RUN, "method": "tools/call", "params": {"name": "xtc_run", """ +
                    """"arguments": {"module": "Hello", "wait": 3600}}}""",
            ).joinToString("\n", postfix = "\n")
    }
}
