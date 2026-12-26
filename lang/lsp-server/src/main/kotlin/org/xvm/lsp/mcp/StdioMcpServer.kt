package org.xvm.lsp.mcp

import org.slf4j.LoggerFactory
import org.xvm.lsp.adapter.Adapter
import org.xvm.lsp.server.STARTUP_LOGGER
import org.xvm.lsp.util.ServerLogs
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import kotlin.time.Duration

/**
 * The MCP mode, `java -jar lsp-server-<version>-all.jar --mcp [--http=<port>] [--tools=<group>,...] [<folder>...]`: an
 * MCP server over standard input and output, in MCP's stdio framing, or with `--http` over HTTP ([McpHttp]), whose tools ask the language server about the folders given, the
 * working directory when none is ([McpWorkspace]), with the adapter that [adapter] makes. `--tools` adds the tools of
 * the groups it names ([ToolGroup]) to the others. Any MCP client starts it with this one command
 * line, its workspace as the arguments: the server reads no host's settings.
 *
 * Standard output carries MCP alone: logging goes to standard error and the server log, and whatever else prints there
 * goes to standard error too.
 *
 * Over HTTP the server takes the requests that carry its token, which the environment gives as [TOKEN], or which it
 * makes up and prints to standard error with its endpoint; it serves until its process is stopped.
 *
 * Answers the exit code once standard input ends: 0, or 2 for an argument that is not a folder or no option of its, for
 * input that cannot be read, for output that cannot be written and for a port that is taken, which the last line on
 * standard error says.
 */
internal fun mcpMode(
    args: List<String>,
    version: String,
    adapter: () -> Adapter,
): Int {
    // before anything prints: what prints to standard output goes to standard error, and MCP alone to standard output,
    // through a stream that fails to write as System.out's PrintStream does not
    val protocol = FileOutputStream(FileDescriptor.out)
    System.setOut(System.err)
    return try {
        val (http, others) = args.partition { it.startsWith(HTTP) }
        val port = http.map { it.removePrefix(HTTP).toIntOrNull()?.takeIf(PORTS::contains) }
        val (options, paths) = others.partition { it.startsWith("--") }
        val groups = options.map { option -> option.removePrefix(TOOLS).takeIf { option.startsWith(TOOLS) }?.let(ToolGroup::named) }
        val folders = paths.ifEmpty { listOf(".") }.map { File(it).canonicalFile }
        val missing = folders.filterNot(File::isDirectory)
        when {
            null in groups -> {
                val unknown = options.filterIndexed { index, _ -> groups[index] == null }
                2.also {
                    System.err.println(
                        "Not an option of the MCP mode, or no tool group's name: ${unknown.joinToString(" ")}\n$USAGE",
                    )
                }
            }

            null in port || port.size > 1 -> {
                2.also { System.err.println("Not one port: ${http.joinToString(" ")}\n$USAGE") }
            }

            missing.isNotEmpty() -> {
                2.also { System.err.println("Not a folder: ${missing.joinToString(" ")}\n$USAGE") }
            }

            else -> {
                val on = groups.filterNotNull().flatten().toSet()
                val startup = LoggerFactory.getLogger(STARTUP_LOGGER)
                val transport = if (port.isEmpty()) "standard input and output" else "HTTP"
                startup.info("Ecstasy MCP server v{}, over {}, for {}", version, transport, folders.joinToString(" "))
                if (on.isNotEmpty()) startup.info("with the tools of {}", on.joinToString { it.flag })
                startup.info("log file: {}", ServerLogs.directory.resolve("server.log").toUri())
                val info = Implementation(SERVER_NAME, version)
                if (port.isEmpty()) {
                    serveMcp(folders, info, adapter, System.`in`, protocol, groups = on)
                } else {
                    OwnWorkspace(folders, adapter).use { serveHttp(mcpServer(it, info, on), port.single() ?: 0) }
                }
                0
            }
        }
    } catch (failure: IOException) {
        2.also { System.err.println("The MCP server stops: ${failure.message ?: failure}") }
    }
}

/**
 * Serves MCP over [input] and [output] as [info], until [input] ends ([McpServer.serve]), with the language server over
 * [folders] in this process, which starts in the background and stops once the tool calls have ended. Its tools are
 * those of the workspace ([workspaceTools]), with those of [groups], and its resources [workspaceResources].
 */
internal fun serveMcp(
    folders: List<File>,
    info: Implementation,
    adapter: () -> Adapter,
    input: InputStream,
    output: OutputStream,
    answerLimit: Duration = ANSWER_LIMIT,
    groups: Set<ToolGroup> = emptySet(),
) {
    OwnWorkspace(folders, adapter).use { mcpServer(it, info, groups).serve(input, output, answerLimit) }
}

private fun mcpServer(
    workspace: McpWorkspace,
    info: Implementation,
    groups: Set<ToolGroup>,
) = McpServer(info, workspaceTools(workspace, info, groups), instructions(groups), workspaceResources())

/** Serves [server] over HTTP on [port] until the process is stopped, and says on standard error how to reach it. */
private fun serveHttp(
    server: McpServer,
    port: Int,
) {
    val given = System.getenv(TOKEN)?.takeIf(String::isNotBlank)
    val token = given ?: ByteArray(TOKEN_BYTES).also(SecureRandom()::nextBytes).toHexString()
    McpHttp(server, port, token).use { http ->
        val shown = if (given == null) token else "<$TOKEN>"
        System.err.println("Ecstasy MCP server at ${http.uri}, for requests with the header Authorization: Bearer $shown")
        Thread.currentThread().join()
    }
}

/** The name in the server's `serverInfo`. */
internal const val SERVER_NAME = "ecstasy"

/** The option that names the tool groups to turn on, as `--tools=explore`. */
private const val TOOLS = "--tools="

/** The option that serves HTTP on the port it names, 0 for any that is free, as `--http=7420`. */
private const val HTTP = "--http="

private val PORTS = 0..65535

/** The environment variable that gives the token of the requests over HTTP. */
private const val TOKEN = "XTC_MCP_TOKEN"

/** The bytes of a token that the server makes up. */
private const val TOKEN_BYTES = 32

private val USAGE =
    "Usage: java -jar lsp-server-<version>-all.jar --mcp [--http=<port>] [--tools=<group>,...] [<folder>...]\n" +
        "Tool groups: ${ToolGroup.entries.joinToString { "${it.flag}, ${it.gist}" }}."
