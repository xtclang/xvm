package org.xvm.lsp.mcp

import org.slf4j.LoggerFactory
import org.xvm.lsp.adapter.Adapter
import org.xvm.lsp.adapter.xdk.XdkAdapter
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
 * MCP server over standard input and output, in MCP's stdio framing, or with `--http` over HTTP ([McpHttp]), whose tools
 * have the language server read, edit, build and run the code in the folders given, the working directory when none is
 * ([McpWorkspace]), always with the compiler, as the tools' answers are its answers. `--tools` names the groups of tools
 * ([ToolGroup]) that are on beside those that always are, or `none`; without it they are [ToolGroup.DEFAULT]. Any MCP
 * client starts the server with this one command line, its workspace as the arguments: the server reads no host's
 * settings.
 *
 * Standard output carries MCP alone: whatever else prints there goes to standard error, as the startup banner, warnings
 * and errors of the log do; the server log has all of it.
 *
 * Over HTTP the server takes the requests that carry its token, which the environment gives as [TOKEN], or which it
 * makes up and prints to standard error with its endpoint; it serves until its process is stopped.
 *
 * Answers the exit code once standard input ends: 0, or 2 for an argument that is not a folder or no option of its, for
 * input that cannot be read, for output that cannot be written, for a port that is taken and for a token that no request
 * could carry, each of which standard error says.
 */
internal fun mcpMode(
    args: List<String>,
    version: String,
): Int {
    // before anything prints: what prints to standard output goes to standard error, and MCP alone to standard output,
    // through a stream that fails to write as System.out's PrintStream does not
    val protocol = FileOutputStream(FileDescriptor.out)
    System.setOut(System.err)
    return try {
        val (http, others) = args.partition { it.startsWith(HTTP) }
        val ports = http.map { option -> option.removePrefix(HTTP).toIntOrNull()?.takeIf { it in PORTS } }
        val (options, paths) = others.partition { it.startsWith("--") }
        val groups = options.map { option -> option.removePrefix(TOOLS).takeIf { option.startsWith(TOOLS) }?.let(ToolGroup::named) }
        val folders = paths.ifEmpty { listOf(".") }.map { File(it).canonicalFile }
        val missing = folders.filterNot(File::isDirectory)
        val token = System.getenv(TOKEN)?.takeIf { http.isNotEmpty() }
        when {
            null in groups -> {
                val unknown = options.filterIndexed { index, _ -> groups[index] == null }
                2.also {
                    System.err.println(
                        "Not an option of the MCP mode, or no tool group's name: ${unknown.joinToString(" ")}\n$USAGE",
                    )
                }
            }

            null in ports || ports.size > 1 -> {
                2.also { System.err.println("Not one port: ${http.joinToString(" ")}\n$USAGE") }
            }

            token != null && !token.matches(VISIBLE) -> {
                2.also { System.err.println("$TOKEN is no token: it is empty, or has a space, a line end or a character beyond ASCII") }
            }

            missing.isNotEmpty() -> {
                2.also { System.err.println("Not a folder: ${missing.joinToString(" ")}\n$USAGE") }
            }

            else -> {
                val on = if (groups.isEmpty()) ToolGroup.DEFAULT else groups.filterNotNull().flatten().toSet()
                val startup = LoggerFactory.getLogger(STARTUP_LOGGER)
                val port = ports.singleOrNull()
                val transport = if (port == null) "standard input and output" else "HTTP"
                startup.info("Ecstasy MCP server v{}, over {}, for {}", version, transport, folders.joinToString(" "))
                if (on.isNotEmpty()) startup.info("with the tools of {}", on.joinToString { it.flag })
                startup.info("log file: {}", ServerLogs.directory.resolve("server.log").toUri())
                // an agent's host starts many a server, and each has its folder of logs
                runCatching { ServerLogs.prune() }.onFailure { startup.warn("Could not prune inactive Ecstasy log sessions", it) }
                val info = Implementation(SERVER_NAME, version)
                if (port == null) {
                    serveMcp(folders, info, ::XdkAdapter, System.`in`, protocol, groups = on)
                } else {
                    OwnWorkspace(folders, adapter = ::XdkAdapter).use {
                        serveHttp(mcpServer(workspaceTools(it, info, on), info, on), port, token)
                    }
                }
                0
            }
        }
    } catch (failure: IOException) {
        failed("The MCP server stops: ${failure.message ?: failure}")
    }
}

/** The exit code of a server that could not serve, once standard error has said [why]. */
private fun failed(why: String): Int = 2.also { System.err.println(why) }

/**
 * Serves MCP over [input] and [output] as [info], until [input] ends ([McpServer.serve]), with the language server over
 * [folders] in this process, which starts in the background and stops once the tool calls have ended. Its tools are
 * those of the workspace ([workspaceTools]), with those of [groups], its resources [workspaceResources], and its prompts
 * [workspacePrompts].
 */
internal fun serveMcp(
    folders: List<File>,
    info: Implementation,
    adapter: () -> Adapter,
    input: InputStream,
    output: OutputStream,
    answerLimit: Duration = ANSWER_LIMIT,
    groups: Set<ToolGroup> = ToolGroup.DEFAULT,
) {
    OwnWorkspace(
        folders,
        adapter = adapter,
    ).use { mcpServer(workspaceTools(it, info, groups), info, groups).serve(input, output, answerLimit) }
}

/** The server of [tools], a workspace's with those of [groups], as [info], whose lists a client may keep for [ttl]. */
internal fun mcpServer(
    tools: List<McpTool>,
    info: Implementation,
    groups: Set<ToolGroup>,
    ttl: Duration = CACHE_TTL,
) = McpServer(info, tools, instructions(groups), workspaceResources(), workspacePrompts(), ttl)

/**
 * Serves [server] over HTTP on [port] until the process is stopped, for requests with the token [given], or with one that
 * it makes up, and says on standard error how to reach it.
 */
private fun serveHttp(
    server: McpServer,
    port: Int,
    given: String?,
) {
    HTTP_LIMITS.forEach { (name, value) -> System.setProperty(name, value) }
    val token = given ?: ByteArray(TOKEN_BYTES).also(SecureRandom()::nextBytes).toHexString()
    val served =
        try {
            McpHttp(server, port, token)
        } catch (failure: IOException) {
            throw IOException("port $port can't be served (${failure.message}); $HTTP takes another, or 0 for any that is free", failure)
        }
    served.use { http ->
        val shown = if (given == null) token else "<$TOKEN>"
        System.err.println("Ecstasy MCP server at ${http.uri}, for requests with the header Authorization: Bearer $shown")
        Thread.currentThread().join()
    }
}

/** The name in the server's `serverInfo`. */
internal const val SERVER_NAME = "ecstasy"

/** The option that names the tool groups that are on, as `--tools=explore,debug`. */
private const val TOOLS = "--tools="

/** The option that serves HTTP on the port it names, 0 for any that is free, as `--http=7420`. */
private const val HTTP = "--http="

private val PORTS = 0..65535

/**
 * The JDK's HTTP server waits for a request for ever, and takes any number of connections, unless its properties say
 * otherwise, which it reads once. Any program on this machine can open them, token or not. The first is the seconds that a
 * request may take to arrive, not its answer: the JDK 25 documentation has it in milliseconds, but the server in seconds.
 */
private val HTTP_LIMITS = mapOf("sun.net.httpserver.maxReqTime" to "10", "jdk.httpserver.maxConnections" to "100")

/** The environment variable that gives the token of the requests over HTTP. */
internal const val TOKEN = "XTC_MCP_TOKEN"

/** What a token is made of, as a header carries it unchanged. */
private val VISIBLE = Regex("[!-~]+")

/** The bytes of a token that the server makes up. */
private const val TOKEN_BYTES = 32

private val USAGE =
    "Usage: java -jar lsp-server-<version>-all.jar --mcp [--http=<port>] [--tools=<group>,...] [<folder>...]\n" +
        "Tool groups: ${ToolGroup.entries.joinToString("; ") { "${it.flag}, ${it.gist}" }}. " +
        "Without --tools, ${ToolGroup.DEFAULT.joinToString(" and ") { it.flag }} are on; --tools=none turns all off."
