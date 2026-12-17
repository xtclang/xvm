package org.xvm.debug

import com.google.gson.JsonParseException
import org.eclipse.lsp4j.jsonrpc.MessageIssueException
import org.eclipse.lsp4j.jsonrpc.RemoteEndpoint
import org.eclipse.lsp4j.jsonrpc.debug.DebugRemoteEndpoint
import org.eclipse.lsp4j.jsonrpc.debug.json.DebugMessageJsonHandler
import org.eclipse.lsp4j.jsonrpc.json.MessageJsonHandler
import org.eclipse.lsp4j.jsonrpc.messages.Message
import org.eclipse.lsp4j.jsonrpc.messages.RequestMessage
import org.eclipse.lsp4j.jsonrpc.messages.ResponseMessage
import org.eclipse.lsp4j.jsonrpc.services.ServiceEndpoints
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

/**
 * A DAP endpoint that takes and gives one JSON message at a time, without the `Content-Length` framing of a stream:
 * the language server's `xtc/debugMessage` notifications carry its messages, and so does a [DebugStream], which frames
 * them over a byte stream itself. [receive] handles a message from the client, and [send] gets each message for it.
 * The endpoint is set up as lsp4j's DAP launcher sets one up over streams.
 */
class DebugMessageEndpoint(
    private val server: XtcDebugServer,
    private val send: (String) -> Unit,
) {
    private val json: MessageJsonHandler
    private val endpoint: RemoteEndpoint

    /** The requests received and not yet answered, by their `seq`: each completes once its answer has gone out. */
    private val unanswered = ConcurrentHashMap<String, CompletableFuture<Unit>>()

    init {
        val methods =
            ServiceEndpoints.getSupportedMethods(XtcDebugClient::class.java) +
                ServiceEndpoints.getSupportedMethods(server.javaClass)
        json = DebugMessageJsonHandler(methods)
        endpoint = DebugRemoteEndpoint(::sent, ServiceEndpoints.toEndpoint(server))
        json.methodProvider = endpoint
        endpoint.jsonHandler = json
        server.connect(ServiceEndpoints.toServiceObject(endpoint, XtcDebugClient::class.java))
    }

    /**
     * Handles one message from the client. A request's answer, like every event, goes out through [send]. The server
     * handles a request with its `seq` at hand, by which a later `cancel` names it.
     */
    fun receive(message: String) = received(message).run()

    /**
     * [message] parsed, as what handles it, which [receive] runs at once. A transport that reads messages on one thread
     * and handles them on another parses each as it reads it, so that one that is not DAP fails the transport, with
     * the [JsonParseException] of text that is not JSON or not a message; a message that is DAP but that the server
     * cannot take, such as a request whose arguments have the wrong types, is answered with an error once it is handled.
     */
    fun received(message: String): Received {
        val (parsed, issues) =
            try {
                (json.parseMessage(message) ?: throw JsonParseException("A message is null")) to null
            } catch (e: MessageIssueException) {
                e.rpcMessage to e.issues
            }
        val request = parsed as? RequestMessage
        if (request != null) unanswered[request.id] = CompletableFuture()
        return Received(request?.method) {
            if (issues == null) {
                server.receiving(request?.id?.toIntOrNull()) { endpoint.consume(parsed) }
            } else {
                endpoint.handle(parsed, issues)
            }
        }
    }

    /** Completes once each request received by now has its answer, as a transport that ends waits for. */
    fun answered(): CompletableFuture<Void> = CompletableFuture.allOf(*unanswered.values.toTypedArray())

    /** Sends [message] to the client; an answer, even one that could not be sent, no longer waits. */
    private fun sent(message: Message) {
        try {
            send(json.serialize(message))
        } finally {
            (message as? ResponseMessage)?.let { unanswered.remove(it.id)?.complete(Unit) }
        }
    }

    /** A message from the client, parsed: [command] is a request's, null for any other message; running it handles it. */
    class Received internal constructor(
        val command: String?,
        private val handle: () -> Unit,
    ) : Runnable {
        override fun run() = handle()
    }
}
