package org.xvm.lsp.server

import org.eclipse.lsp4j.ConfigurationParams
import org.eclipse.lsp4j.MessageActionItem
import org.eclipse.lsp4j.MessageParams
import org.eclipse.lsp4j.PublishDiagnosticsParams
import org.eclipse.lsp4j.ShowMessageRequestParams
import org.eclipse.lsp4j.jsonrpc.Launcher
import org.eclipse.lsp4j.services.LanguageClient
import org.eclipse.lsp4j.services.LanguageServer
import org.xvm.lsp.run.currentJava
import org.xvm.testing.awaited
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors

/**
 * The packaged language server, the fat jar that compilerStdioTest builds, or [jar], in a JVM of its own: [jvmOptions]
 * go before `-jar` and [args] after it, [configure] sets the rest of its process up, such as its folder and environment,
 * and its standard error goes to [stderr]. [server] is its proxy, of [remote], with [client] as its client, over its
 * standard input and output. Closing it ends its process, where that has not ended, and fails where it cannot reap it.
 */
internal class PackagedServer<S : LanguageServer>(
    remote: Class<S>,
    client: LanguageClient,
    private val stderr: Path,
    jvmOptions: List<String>,
    args: List<String> = emptyList(),
    jar: Path = jar(),
    configure: ProcessBuilder.() -> Unit = {},
) : AutoCloseable {
    val process: Process =
        ProcessBuilder(listOf(currentJava()) + jvmOptions + listOf("-jar", "$jar") + args)
            .apply(configure)
            .redirectError(stderr.toFile())
            .start()
    private val executor = Executors.newVirtualThreadPerTaskExecutor()
    val launcher: Launcher<S> =
        try {
            Launcher
                .Builder<S>()
                .setLocalService(client)
                .setRemoteInterface(remote)
                .setInput(process.inputStream)
                .setOutput(process.outputStream)
                .setExecutorService(executor)
                .create()
        } catch (e: Exception) {
            process.destroyForcibly()
            process.awaited()
            executor.shutdownNow()
            throw e
        }
    private val listening = launcher.startListening()
    val server: S = launcher.remoteProxy

    /** The end of its standard error, for a failure's message. */
    fun log(): String = Files.readString(stderr).takeLast(8192)

    override fun close() {
        try {
            // only once the test has checked how it exited: reaping a process that would not end is no success
            if (process.isAlive) process.destroyForcibly()
            check(process.awaited()) { "Could not reap test server ${process.pid()}. ${log()}" }
        } finally {
            listening.cancel(true)
            executor.shutdownNow()
            process.outputStream.close()
            process.inputStream.close()
        }
    }

    companion object {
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

        /** The packaged server's fat jar, which compilerStdioTest names. */
        fun jar(): Path = Path.of(requireNotNull(System.getProperty("xtc.lsp.jar")) { "Run the compilerStdioTest Gradle task" })
    }
}

/** A client that takes what the server sends it and does nothing with it, and answers a configuration request with no settings. */
internal open class NoOpLanguageClient : LanguageClient {
    override fun telemetryEvent(value: Any?) = Unit

    override fun publishDiagnostics(params: PublishDiagnosticsParams) = Unit

    override fun showMessage(params: MessageParams) = Unit

    override fun showMessageRequest(params: ShowMessageRequestParams): CompletableFuture<MessageActionItem> =
        CompletableFuture.completedFuture(null)

    override fun logMessage(params: MessageParams) = Unit

    override fun configuration(params: ConfigurationParams): CompletableFuture<List<Any>> =
        CompletableFuture.completedFuture(params.items.map { emptyMap<String, Any>() })
}
