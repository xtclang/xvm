@file:JvmName("XtcLanguageServerLauncherKt")

package org.xvm.lsp.server

import org.eclipse.lsp4j.jsonrpc.Launcher
import org.eclipse.lsp4j.jsonrpc.MessageConsumer
import org.eclipse.lsp4j.jsonrpc.RemoteEndpoint
import org.slf4j.LoggerFactory
import org.slf4j.bridge.SLF4JBridgeHandler
import org.xvm.lsp.adapter.Adapter
import org.xvm.lsp.adapter.mock.MockAdapter
import org.xvm.lsp.adapter.treesitter.TreeSitterAdapter
import org.xvm.lsp.adapter.xdk.XdkAdapter
import org.xvm.lsp.adapter.xdk.bundledXdkBuild
import org.xvm.lsp.cli.debugAdapter
import org.xvm.lsp.mcp.ToolGroup
import org.xvm.lsp.mcp.mcpMode
import org.xvm.lsp.protocol.ServerOptions
import org.xvm.lsp.protocol.XtcClientProtocol
import org.xvm.lsp.protocol.XtcProtocol
import org.xvm.lsp.util.ServerLogs
import java.io.InputStream
import java.io.OutputStream
import java.lang.invoke.MethodHandles
import java.util.Properties
import java.util.concurrent.Executors
import kotlin.system.exitProcess

/**
 * Launcher for the Ecstasy Language Server.
 *
 * Usage: `java -jar lsp-server-<version>-all.jar`, which speaks LSP over stdio. With `--dap [<folder>...]`, the process
 * is the debug adapter instead, which speaks DAP over stdio and only attaches ([debugAdapter]); with `--mcp [<folder>...]`,
 * it is an MCP server over stdio or HTTP, whose tools ask the language server in the process ([mcpMode]); `--version` prints the
 * versions that a client of the server gets ([versionText]), and `--help` the usage. Other arguments start the language
 * server as none do: a client adds its own, as vscode-languageclient adds `--stdio`, and one that the server does not
 * know is warned of, so that an editor's setup that passes one keeps working.
 *
 * Adapter Selection:
 * - Select at startup with `java -Dxtc.lsp.adapter=treesitter -jar lsp-server-<version>-all.jar`.
 * - Otherwise use the build default, configured with `-Plsp.adapter=compiler`.
 * - The shipped default is 'compiler'; both real adapters are bundled in the same JAR.
 * - Use 'compiler' for real diagnostics from the Ecstasy compiler and its bundled XDK libraries
 * - Use 'mock' for regex-based features (no native dependencies)
 *
 * Important: This LSP server uses stdio for communication. No logging goes to stdout, which carries
 * the JSON-RPC protocol: stderr gets warnings, errors and the startup banner, and server.log the rest.
 */
private val logger by lazy { LoggerFactory.getLogger(launcherClass) }

// the logger's class, read outside the lambda, whose lookup class is its own; the logger is lazy so that --help and
//  --version, which log nothing, start no logging and write no log files
private val launcherClass: Class<*> = MethodHandles.lookup().lookupClass()

/** The logger of the startup banner, which logback.xml sends to stderr at any threshold. */
internal const val STARTUP_LOGGER = "org.xvm.lsp.startup"

// Static initializer runs before any SLF4J initialization to suppress
// SLF4J's informational messages that would otherwise go to stdout and
// corrupt the JSON-RPC protocol stream.
private val initBlock =
    run {
        System.setProperty("slf4j.internal.verbosity", "WARN")
    }

/** Load build properties from the embedded lsp-version.properties file. */
private fun loadBuildProperties(): Properties =
    Properties().apply {
        Thread
            .currentThread()
            .contextClassLoader
            ?.getResourceAsStream("lsp-version.properties")
            ?.use { load(it) }
    }

/** Adapter backend types for the LSP server. */
internal enum class AdapterBackend(
    val displayName: String,
) {
    MOCK("Mock"),
    TREE_SITTER("Tree-sitter"),
    COMPILER("Ecstasy Compiler"),
    ;

    companion object {
        /** An IDE restart can override the bundled default without rebuilding the server. */
        fun resolve(
            buildSetting: String?,
            startupSetting: String?,
        ): AdapterBackend = fromSetting(startupSetting ?: buildSetting)

        fun fromSetting(setting: String? = null): AdapterBackend =
            when (setting?.lowercase()) {
                "mock" -> MOCK

                "treesitter",
                "tree-sitter",
                -> TREE_SITTER

                null,
                "compiler",
                "xtc",
                "full",
                -> COMPILER

                else -> {
                    throw IllegalArgumentException(
                        "Unknown lsp.adapter '$setting'; expected treesitter, compiler or mock",
                    )
                }
            }
    }
}

/**
 * Create the appropriate adapter for this server process.
 *
 * @param requested The backend selected at startup or by the build default
 * @return The configured adapter and which backend is active
 */
private fun createAdapter(requested: AdapterBackend): Pair<Adapter, AdapterBackend> =
    when (requested) {
        AdapterBackend.COMPILER -> {
            logger.info("using the Ecstasy compiler for diagnostics and document symbols")
            XdkAdapter() to AdapterBackend.COMPILER
        }

        AdapterBackend.TREE_SITTER -> {
            try {
                TreeSitterAdapter() to AdapterBackend.TREE_SITTER
            } catch (e: UnsatisfiedLinkError) {
                logger.error(
                    "tree-sitter native library not found, falling back to mock adapter",
                    e,
                )
                logger.warn(
                    "to use tree-sitter, build the native library: ./gradlew :lang:tree-sitter:buildAllNativeLibrariesOnDemand",
                )
                MockAdapter() to AdapterBackend.MOCK
            } catch (e: Exception) {
                logger.error("failed to initialize tree-sitter adapter, falling back to mock", e)
                MockAdapter() to AdapterBackend.MOCK
            }
        }

        AdapterBackend.MOCK -> MockAdapter() to AdapterBackend.MOCK
    }

/** The Mock adapter answers when Tree-sitter could not start; the user is told, not only the log. */
internal fun fallbackWarning(
    requested: AdapterBackend,
    backend: AdapterBackend,
): String? =
    if (requested == AdapterBackend.TREE_SITTER && backend == AdapterBackend.MOCK) {
        "The Tree-sitter adapter could not start, so the Ecstasy language server is using the Mock adapter, " +
            "which offers only basic pattern-based features. Switch to the Ecstasy Compiler adapter, or see the " +
            "language server log for the cause."
    } else {
        null
    }

fun main(args: Array<String>) {
    // Ensure init block runs
    @Suppress("UNUSED_EXPRESSION")
    initBlock

    // lsp4j logs with java.util.logging, whose own handler writes each record to stderr, the editor's console: to
    // logback instead, which keeps lsp4j's errors only, as logback.xml says, and writes them to server.log too
    SLF4JBridgeHandler.removeHandlersForRootLogger()
    SLF4JBridgeHandler.install()

    // the command line's other modes, which speak no LSP over standard input and output
    when (args.firstOrNull()) {
        "--dap" -> exitProcess(debugAdapter(args.drop(1)))
        "--mcp" -> exitProcess(mcpMode(args.drop(1), loadBuildProperties().getProperty("lsp.version", "unknown")))
        "--help", "-h" -> exitProcess(0.also { print(USAGE) })

        "--version" -> exitProcess(0.also { print(versionText()) })
    }
    // a client's own arguments start the language server too, such as vscode-languageclient's --stdio
    val unknown = args.filter { it != "--stdio" }
    if (unknown.isNotEmpty()) logger.warn("ignoring the arguments that the server does not take: {}", unknown.joinToString(" "))
    // the library settings that 0.5.0 read as system properties, which the client now sends at initialize
    listOf("compileLibraries", "replaceLibraries").filter { System.getProperty("xtc.lsp.$it") != null }.forEach {
        logger.warn("ignoring -Dxtc.lsp.{}: send initializationOptions.{}.{} instead", it, ServerOptions.KEY, it)
    }

    // Read the process override before constructing any adapter or negotiating capabilities.
    val buildProps = loadBuildProperties()
    val requested = requestedBackend(buildProps)
    val version = buildProps.getProperty("lsp.version", "unknown")

    // Each connection owns a single adapter for its lifetime.
    val (adapter, backend) = createAdapter(requested)

    // Log startup banner prominently
    // as a file: URI, which the editors' consoles make a link that opens the log
    val logFile = ServerLogs.directory.resolve("server.log").toUri()
    runCatching { ServerLogs.prune() }.onFailure { logger.warn("Could not prune inactive Ecstasy log sessions", it) }
    // on stderr also where it shows only warnings and errors, so that the editor's console says where the rest is
    val startup = LoggerFactory.getLogger(STARTUP_LOGGER)
    startup.info("========================================")
    startup.info("Ecstasy Language Server v$version")
    startup.info("backend: ${backend.displayName}")
    startup.info("log file: $logFile")
    startup.info("========================================")

    when (backend) {
        AdapterBackend.TREE_SITTER -> {
            logger.info(
                "tree-sitter provides: syntax highlighting, document symbols, completions, go-to-definition",
            )
        }

        AdapterBackend.COMPILER -> {
            logger.info("compiler features are negotiated with the connected editor during initialization")
            logger.info("the compiler uses the XDK libraries bundled with this server")
        }

        AdapterBackend.MOCK -> {
            logger.info("mock backend provides: basic symbol detection (regex-based)")
            if (requested == AdapterBackend.TREE_SITTER) {
                logger.warn(
                    "tree-sitter was requested but failed to initialize - check native library",
                )
            }
        }
    }

    // Create the server
    val server = XtcLanguageServer(adapter, ::exitProcess, fallbackWarning(requested, backend))

    // Launch with stdio
    try {
        launchStdio(server, System.`in`, System.out)
    } finally {
        // EOF can replace the exit notification when the IDE closes or crashes.
        server.exit()
    }
}

/** The adapter that the build's default, [buildProps], and the process's `-Dxtc.lsp.adapter`, which overrides it, select. */
private fun requestedBackend(buildProps: Properties): AdapterBackend =
    AdapterBackend.resolve(buildProps.getProperty("lsp.adapter"), System.getProperty("xtc.lsp.adapter"))

private val USAGE =
    """
    |Usage:
    |  java -jar lsp-server-<version>-all.jar [--stdio]
    |      the Ecstasy language server, over standard input and output
    |  java -jar lsp-server-<version>-all.jar --dap [<folder>...]
    |      the debug adapter, over standard input and output: it attaches to a program run with
    |      --debug listen:<host>:<port>, whose sources are under the folders (the working directory)
    |  java -jar lsp-server-<version>-all.jar --mcp [--http=<port>] [--tools=<group>,...] [<folder>...]
    |      an MCP server for coding agents, over standard input and output, or over HTTP at
    |      http://127.0.0.1:<port>/mcp, for requests with the token of XTC_MCP_TOKEN, or with one that it
    |      prints; its tools read, edit, build and run the code in the folders (the working directory);
    |      --tools names the groups of tools that are on, or none (without it: ${ToolGroup.DEFAULT.joinToString { it.flag }}), of
    ${ToolGroup.entries.joinToString("\n") { "|        ${it.flag}: ${it.gist}" }}
    |  java -jar lsp-server-<version>-all.jar --version
    |      the server's version, the commit of the XDK that it bundles, and the version of its xtc/ messages
    |  java -cp lsp-server-<version>-all.jar org.xvm.lsp.cli.XtcFormatter [--check | --write] <file or folder>...
    |      the formatter
    |
    """.trimMargin()

/**
 * What `--version` prints, each as a client of the running server gets it: the server's name and version, as the
 * `initialize` result's `serverInfo` has them, without the commit; `xdkCommit`, the commit that the bundled XDK was built
 * at, as `xtc/languageServiceStatus` has it, `?` where its build names none; and `xtcProtocol`, the version of the `xtc/`
 * messages, as the `initialize` result's `capabilities.experimental` has it.
 */
private fun versionText(): String =
    """
    |${XtcLanguageServer.NAME} ${loadBuildProperties().getProperty("lsp.version", "?")}
    |xdkCommit ${bundledXdkBuild().knownCommit ?: "?"}
    |${XtcProtocol.CAPABILITY} ${XtcProtocol.VERSION}
    |
    """.trimMargin()

/** Launch the server using stdio for communication. This is what VS Code and most editors use. */
fun launchStdio(
    server: XtcLanguageServer,
    input: InputStream,
    output: OutputStream,
) {
    // Own the dispatcher as well as the server: LSP4J's default cached platform-thread
    // executor survives EOF, and adapter workers can keep the JVM alive indefinitely.
    val executor = Executors.newVirtualThreadPerTaskExecutor()
    val trace = ProtocolTrace(server.clientTrace, server.openRequests, server.messages)
    val lifecycle = ProtocolLifecycle()
    try {
        val launcher: Launcher<XtcClientProtocol> =
            object : Launcher.Builder<XtcClientProtocol>() {
                override fun wrapMessageConsumer(consumer: MessageConsumer): MessageConsumer =
                    lifecycle.wrap(
                        trace.wrap(
                            super.wrapMessageConsumer(consumer),
                            received = consumer is RemoteEndpoint,
                        ),
                        received = consumer is RemoteEndpoint,
                    )
            }.setLocalService(server)
                .setRemoteInterface(XtcClientProtocol::class.java)
                .setInput(input)
                .setOutput(output)
                .setExecutorService(executor)
                .create()
        server.connect(launcher.remoteProxy)
        launcher.startListening().get()
    } catch (e: Exception) {
        when (e) {
            is InterruptedException -> {
                Thread.currentThread().interrupt()
                logger.error("server interrupted", e)
            }

            else -> {
                logger.error("server error", e)
            }
        }
    } finally {
        trace.close()
        executor.shutdownNow()
        server.close()
    }
}
