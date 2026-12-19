package org.xvm.debug

import org.eclipse.lsp4j.jsonrpc.JsonRpcException
import org.slf4j.LoggerFactory
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * DAP's base protocol over a byte stream, as a client that starts a debug adapter speaks it over the adapter's standard
 * input and output: each message is a `Content-Length` header, any others, a blank line, and that many bytes of JSON in
 * UTF-8. [serve] connects an [XtcDebugServer] to the stream through a [DebugMessageEndpoint], as the language server
 * connects its sessions to its `xtc/debugMessage` notifications: only the transport differs. It frames the messages
 * itself rather than through lsp4j's DAP launcher over streams so that they go through that endpoint too, and so are
 * handled in order on a thread of their own, with [DebugMessageEndpoint.answered] for the end of the input to wait for.
 * The other end of the stream uses it too, as a test's client does, with [read] and [write].
 *
 * [answerLimit] is how long the requests read before the input ended may take to be answered, [ANSWER_LIMIT] unless a
 * test sets a shorter one.
 */
class DebugStream(
    input: InputStream,
    private val output: OutputStream,
    private val answerLimit: Duration = ANSWER_LIMIT,
) {
    private val input = input.buffered()

    /** Sends one message at a time: the server sends its answers and events from several threads. */
    private val sending = ReentrantLock()

    /** The first failure to write a message, which fails [serve] once it ends. */
    private val writeFailure = AtomicReference<IOException>()

    /** Whether the session's output has ended ([end]), after which no message goes out; set holding [sending]. */
    @Volatile
    private var ended = false

    /**
     * Handles each message from the client with [server] on [messages], in order and never on the reader, as the
     * language server's sessions handle theirs, until the input ends or the client disconnects, after which it reads no
     * more; then returns once each request read by then has its answer, or after [answerLimit]: a client that ends its
     * input right after a `disconnect` still gets the answer, and one that keeps it open gets the answer and the end of
     * the session. A message that is not framed as the protocol says, or is not DAP, fails the stream with an
     * [IOException] at once, and a failure to write a message does once the session ends.
     */
    fun serve(
        server: XtcDebugServer,
        messages: Executor,
    ) {
        val endpoint = DebugMessageEndpoint(server, ::write)
        for (message in generateSequence(::read)) {
            val received =
                try {
                    endpoint.received(message)
                } catch (failure: RuntimeException) {
                    // the endpoint answers a request that it cannot take; whatever else fails to parse is not DAP
                    throw IOException("A message is not DAP: ${failure.message ?: failure.javaClass.simpleName}", failure)
                }
            messages.execute(received)
            // the client's last request: the session ends once it has its answer
            if (received.command == DISCONNECT) break
        }
        val answered =
            endpoint
                .answered()
                .thenApply { true }
                .completeOnTimeout(false, answerLimit.inWholeMilliseconds, MILLISECONDS)
        if (!answered.join()) logger.warn("the session ends with requests still unanswered after {}", answerLimit)
        writeFailure.get()?.let { throw IOException("A message could not be written: ${it.message ?: it.javaClass.simpleName}", it) }
    }

    /** The next message's JSON; null where the input ends between two messages. */
    fun read(): String? {
        val headers = mutableListOf<String>()
        while (true) {
            val line = line() ?: if (headers.isEmpty()) return null else throw EOFException("The input ended in a message's header")
            when {
                line.isNotEmpty() -> headers += line
                headers.isNotEmpty() -> break
            }
        }
        val length =
            headers.firstNotNullOfOrNull { header -> CONTENT_LENGTH.matchEntire(header)?.let { it.groupValues[1].toIntOrNull() } }
                ?: throw IOException("A message has no Content-Length header: $headers")
        val content = input.readNBytes(length)
        if (content.size < length) throw EOFException("The input ended in a message of $length bytes, after ${content.size}")
        return String(content, Charsets.UTF_8)
    }

    /**
     * Sends [message], the JSON of one message, with its header; an [IOException] is rethrown as lsp4j's
     * [JsonRpcException], as its StreamMessageConsumer does.
     */
    fun write(message: String) {
        val content = message.toByteArray(Charsets.UTF_8)
        sending.withLock {
            if (ended) {
                logger.debug("the session has ended: a message of {} bytes is not sent", content.size)
                return
            }
            try {
                output.write("Content-Length: ${content.size}\r\n\r\n".toByteArray(Charsets.US_ASCII))
                output.write(content)
                output.flush()
            } catch (failure: IOException) {
                writeFailure.compareAndSet(null, failure)
                throw JsonRpcException(failure)
            }
        }
    }

    /**
     * Ends the session's output: a message that another thread is writing goes out whole first, and none goes out after,
     * so that the output, which the caller may close next, never ends inside a message. A program's events come on its
     * connection's thread, as the `terminated` of its end does, and may come after the session has ended. A message that
     * takes over [limit] to go out, as one to a client that has stopped reading does, is not waited for: the output ends
     * with a warning, and may then end inside that message.
     */
    fun end(limit: Duration) {
        if (sending.tryLock(limit.inWholeMilliseconds, MILLISECONDS)) {
            try {
                ended = true
            } finally {
                sending.unlock()
            }
        } else {
            ended = true
            logger.warn("a message took over {} to send: the session's output ends without it", limit)
        }
    }

    /** The next header line, without its line end; null where the input ends before it. */
    private fun line(): String? {
        val bytes = ByteArrayOutputStream()
        while (true) {
            when (val next = input.read()) {
                -1 -> return bytes.takeIf { it.size() > 0 }?.toString(Charsets.US_ASCII)
                '\n'.code -> return bytes.toString(Charsets.US_ASCII).removeSuffix("\r")
                else -> bytes.write(next)
            }
        }
    }

    companion object {
        /**
         * How long the requests read before the input ended may take to be answered: longer than a `disconnect` waits
         * for its program to stop, and an attach for its program to answer, 10 seconds each.
         */
        val ANSWER_LIMIT = 15.seconds

        /** The request that ends a session: nothing after it is read, and the session ends once it has its answer. */
        private const val DISCONNECT = "disconnect"

        private val CONTENT_LENGTH = Regex("""Content-Length:\s*(\d+)\s*""", RegexOption.IGNORE_CASE)

        private val logger = LoggerFactory.getLogger(DebugStream::class.java)
    }
}
