package org.xtclang.idea.lsp

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.HttpURLConnection.HTTP_CONFLICT
import java.net.HttpURLConnection.HTTP_FORBIDDEN
import java.net.HttpURLConnection.HTTP_INTERNAL_ERROR
import java.net.HttpURLConnection.HTTP_NOT_FOUND
import java.net.HttpURLConnection.HTTP_OK
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Editor-owned, authenticated loopback control for the CLI. The endpoint outlives server restarts,
 * accepts only status/restart operations, and removes its discovery file when the project closes;
 * as it starts, it removes those of editors that have exited ([removeExited]).
 * Project paths are queried live; the token never appears in responses or logs.
 */
internal class ServerControlEndpoint(
    directory: Path,
    private val projects: () -> List<String>,
    private val restart: () -> CompletableFuture<*>,
) : AutoCloseable {
    private val id = UUID.randomUUID().toString()
    private val token = UUID.randomUUID().toString() + UUID.randomUUID().toString()
    private val busy = AtomicBoolean()
    private val closed = AtomicBoolean()
    private val gson = Gson()
    private val executor = Executors.newFixedThreadPool(2) { Thread(it, "xtc-editor-control").apply { isDaemon = true } }
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 8)
    private val descriptor = directory.resolve("$id.json")

    init {
        try {
            Files.createDirectories(directory)
            require(!Files.isSymbolicLink(directory)) { "Control directory must not be a symbolic link" }
            val posix = Files.getFileStore(directory).supportsFileAttributeView("posix")
            if (posix) Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"))
            val _ = runCatching { removeExited(directory) }
            server.executor = executor
            server.createContext("/") { exchange -> exchange.use { handle(it) } }
            server.start()
            val attributes =
                if (posix) {
                    arrayOf(
                        PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")),
                    )
                } else {
                    emptyArray()
                }
            Files.createFile(descriptor, *attributes)
            Files.writeString(descriptor, gson.toJson(status() + mapOf("port" to server.address.port, "token" to token)))
        } catch (failure: Exception) {
            close()
            throw failure
        }
    }

    private fun status(): Map<String, Any> =
        mapOf("version" to 1, "id" to id, "ide" to "intellij", "pid" to ProcessHandle.current().pid(), "projects" to projects())

    private fun handle(exchange: HttpExchange) {
        val authorization = exchange.requestHeaders.getFirst("Authorization").orEmpty()
        if (exchange.requestHeaders.containsKey("Origin") ||
            !MessageDigest.isEqual(authorization.toByteArray(), "Bearer $token".toByteArray())
        ) {
            reply(exchange, HTTP_FORBIDDEN, mapOf("error" to "Unauthorized"))
            return
        }
        when (exchange.requestMethod to exchange.requestURI.toString()) {
            "GET" to "/status" -> reply(exchange, HTTP_OK, status())

            "POST" to "/restart" -> {
                if (!busy.compareAndSet(false, true)) {
                    reply(exchange, HTTP_CONFLICT, mapOf("error" to "Restart already in progress"))
                    return
                }
                try {
                    val pending =
                        runCatching {
                            check(!closed.get()) { "Project is closing" }
                            restart()
                        }.onFailure { busy.set(false) }.getOrThrow()
                    pending.whenComplete { _, _ -> busy.set(false) }
                    pending.get(60, SECONDS)
                    reply(exchange, HTTP_OK, status() + ("message" to "Server restarted; the editor is resynchronizing open buffers."))
                } catch (failure: Exception) {
                    reply(exchange, HTTP_INTERNAL_ERROR, mapOf("error" to (failure.cause?.message ?: failure.message ?: "Restart failed")))
                }
            }

            else -> reply(exchange, HTTP_NOT_FOUND, mapOf("error" to "Unknown operation"))
        }
    }

    private fun reply(
        exchange: HttpExchange,
        code: Int,
        value: Map<String, Any>,
    ) {
        val bytes = gson.toJson(value).toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.set("Content-Type", "application/json")
        exchange.sendResponseHeaders(code, bytes.size.toLong())
        exchange.responseBody.write(bytes)
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        server.stop(0)
        executor.shutdownNow()
        Files.deleteIfExists(descriptor)
    }

    companion object {
        /** The environment variable that moves the discovery files, which `xtc-lsp` reads too. */
        const val DIRECTORY_VARIABLE = "XTC_EDITOR_CONTROL_DIR"

        /** The largest discovery file that [removeExited] reads, as `xtc-lsp` reads none larger. */
        private const val RECORD_LIMIT = 65536L

        /**
         * The directory of the discovery files: [DIRECTORY_VARIABLE]'s where that is an absolute path, and else
         * `~/.xtc/editor-control`, on every platform. A value that is set but is not an absolute path goes to [ignored].
         */
        fun directory(
            environment: Map<String, String> = System.getenv(),
            home: String = System.getProperty("user.home"),
            ignored: (String) -> Unit = {},
        ): Path {
            val value = environment[DIRECTORY_VARIABLE]?.takeIf { it.isNotBlank() }
            val moved = value?.let { runCatching { Path.of(it) }.getOrNull() }?.takeIf { it.isAbsolute }
            if (value != null && moved == null) ignored(value)
            return moved ?: Path.of(home, ".xtc", "editor-control")
        }

        /**
         * Deletes the discovery files in [directory] of editors whose process is not [running], as one that crashed or
         * was killed, or a test's, leaves, and returns the number deleted. A file that is not a discovery file, or that
         * cannot be read whole, as one that its editor is still writing, is kept, and so is a link.
         */
        fun removeExited(
            directory: Path,
            running: (Long) -> Boolean = { pid -> ProcessHandle.of(pid).map { it.isAlive }.orElse(false) },
        ): Int =
            Files
                .list(directory)
                .use { paths ->
                    paths.filter { it.fileName.toString().endsWith(".json") && Files.isRegularFile(it, NOFOLLOW_LINKS) }.toList()
                }.count { file ->
                    val pid = runCatching { process(file) }.getOrNull()
                    pid != null && !running(pid) && runCatching { Files.deleteIfExists(file) }.getOrDefault(false)
                }

        /** The process of the editor that wrote the discovery file [file], or null where it is not one. */
        private fun process(file: Path): Long? {
            if (Files.size(file) > RECORD_LIMIT) return null
            val record = JsonParser.parseString(Files.readString(file)).asJsonObject
            return record["pid"]?.asLong?.takeIf { record["version"]?.asInt == 1 && it > 0 }
        }
    }
}
