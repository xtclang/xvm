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
import kotlin.time.Duration

/**
 * The MCP mode, `java -jar lsp-server-<version>-all.jar --mcp [<folder>...]`: an MCP server over standard input and
 * output, in MCP's stdio framing, whose tools ask the language server about the folders given, the working directory
 * when none is ([McpWorkspace]), with the adapter that [adapter] makes. Any MCP client starts it with this one command
 * line, its workspace as the arguments: the server reads no host's settings.
 *
 * Standard output carries MCP alone: logging goes to standard error and the server log, and whatever else prints there
 * goes to standard error too.
 *
 * Answers the exit code once standard input ends: 0, or 2 for an argument that is not a folder, for input that cannot be
 * read and for output that cannot be written, which the last line on standard error says.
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
        val folders = args.ifEmpty { listOf(".") }.map { File(it).canonicalFile }
        val missing = folders.filterNot(File::isDirectory)
        if (missing.isNotEmpty()) {
            2.also { System.err.println("Not a folder: ${missing.joinToString(" ")}\n$USAGE") }
        } else {
            val startup = LoggerFactory.getLogger(STARTUP_LOGGER)
            startup.info("Ecstasy MCP server v{}, over standard input and output, for {}", version, folders.joinToString(" "))
            startup.info("log file: {}", ServerLogs.directory.resolve("server.log").toUri())
            serveMcp(folders, Implementation(SERVER_NAME, version), adapter, System.`in`, protocol)
            0
        }
    } catch (failure: IOException) {
        2.also { System.err.println("The MCP server stops: ${failure.message ?: failure}") }
    }
}

/**
 * Serves MCP over [input] and [output] as [info], until [input] ends ([McpServer.serve]), with the language server over
 * [folders] in this process, which starts in the background and stops once the tool calls have ended. Its tools are
 * those of the workspace ([workspaceTools]).
 */
internal fun serveMcp(
    folders: List<File>,
    info: Implementation,
    adapter: () -> Adapter,
    input: InputStream,
    output: OutputStream,
    answerLimit: Duration = ANSWER_LIMIT,
) {
    McpWorkspace(folders, adapter).use { workspace ->
        McpServer(info, workspaceTools(workspace, info), INSTRUCTIONS).serve(input, output, answerLimit)
    }
}

/** The name in the server's `serverInfo`. */
internal const val SERVER_NAME = "ecstasy"

private const val USAGE = "Usage: java -jar lsp-server-<version>-all.jar --mcp [<folder>...]"
