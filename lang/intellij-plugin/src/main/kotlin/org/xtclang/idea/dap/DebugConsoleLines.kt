package org.xtclang.idea.dap

import com.google.gson.JsonObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * The lines typed in a debug session's console. IntelliJ writes them to the session's process input, which is also
 * the stream that LSP4IJ's DAP client writes its messages to, and LSP4IJ 0.21.0 sends no `evaluate` of its own for
 * them. Each is what a line typed in a debug console is to the debug adapter: an `evaluate` request in the `repl`
 * context, in the top frame of the fiber that stopped, where it runs as code; or, while the program runs, the
 * program's console input. The answer to one is console output, as the adapter's other output is, and the client
 * never sees the request or its response.
 */
internal class DebugConsoleLines {
    private val seq = AtomicInteger(FIRST_SEQ)
    private val asked = ConcurrentHashMap.newKeySet<Int>()

    /**
     * Where the program stopped; null while it runs. The client's requests and the session's messages change it on threads
     * of their own, so a stop takes its frame only from the answer to the stack trace that was asked for since it, not
     * from one that comes late, after the program ran on or stopped again.
     */
    private val stop = AtomicReference<Stop?>()

    /**
     * A stop of the fiber [thread], with the number of the client's first request for its stack since, once it has [asked],
     * and the top [frame] of the answer.
     */
    private data class Stop(
        val thread: Int?,
        val asked: Int? = null,
        val frame: Int? = null,
    )

    /** The request that evaluates a typed [line], without its line end. */
    fun request(line: String): JsonObject {
        val number = seq.incrementAndGet()
        asked += number
        return JsonObject().apply {
            addProperty("seq", number)
            addProperty("type", "request")
            addProperty("command", "evaluate")
            add(
                "arguments",
                JsonObject().apply {
                    addProperty("expression", line.trimEnd('\n', '\r'))
                    addProperty("context", "repl")
                    stop.get()?.frame?.let { addProperty("frameId", it) }
                },
            )
        }
    }

    /** Sees a [message] that the client sends: a request that resumes the program, or that asks for the stopped fiber's stack. */
    fun sent(message: JsonObject) {
        if (message["type"]?.asString != "request") return
        when (message["command"]?.asString) {
            in RESUMES -> stop.set(null)

            "stackTrace" -> {
                val thread = message["arguments"]?.asJsonObject?.get("threadId")?.asInt
                stop.updateAndGet { at ->
                    at?.takeIf { it.asked == null && it.thread == thread }?.copy(asked = message["seq"]?.asInt) ?: at
                }
            }
        }
    }

    /**
     * Sees a [message] that the session sends, which may stop the program or give its stack, and answers what the
     * client gets for it: the message itself; for the response to a typed line, the console output that shows its
     * answer or its failure, or nothing when it has neither, as the program's input has.
     */
    fun received(message: JsonObject): JsonObject? {
        val type = message["type"]?.asString
        if (type == "event") {
            when (message["event"]?.asString) {
                "stopped" -> stop.set(Stop(message["body"]?.asJsonObject?.get("threadId")?.asInt))
                "continued", "exited", "terminated" -> stop.set(null)
            }
            return message
        }
        if (type != "response") return message
        val answered = message["request_seq"]?.asInt
        if (answered != null && asked.remove(answered)) return answer(message)
        if (message["command"]?.asString == "stackTrace" && message["success"]?.asBoolean == true) {
            stop.updateAndGet { at -> at?.takeIf { answered != null && it.asked == answered }?.copy(frame = topFrame(message)) ?: at }
        }
        return message
    }

    /** The first frame's ID in the response to a stack trace; null when it has no frame. */
    private fun topFrame(response: JsonObject): Int? =
        response["body"]
            ?.asJsonObject
            ?.getAsJsonArray("stackFrames")
            ?.firstOrNull()
            ?.asJsonObject
            ?.get("id")
            ?.asInt

    /** The console output for the response to a typed line: its result, or its failure's message; none without either. */
    private fun answer(response: JsonObject): JsonObject? {
        val succeeded = response["success"]?.asBoolean == true
        val text =
            if (succeeded) {
                response["body"]?.asJsonObject?.get("result")?.asString
            } else {
                response["message"]?.asString
            }
        if (text.isNullOrEmpty()) return null
        return JsonObject().apply {
            addProperty("seq", seq.incrementAndGet())
            addProperty("type", "event")
            addProperty("event", "output")
            add(
                "body",
                JsonObject().apply {
                    addProperty("category", if (succeeded) "console" else "stderr")
                    addProperty("output", "$text\n")
                },
            )
        }
    }

    private companion object {
        /** Above any sequence number the client gives its own messages, so that a typed line's answer is told apart. */
        const val FIRST_SEQ = 1_000_000_000

        /** The requests after which the program runs on, so that a typed line is its input until it stops again. */
        val RESUMES = setOf("continue", "next", "stepIn", "stepOut", "stepBack", "reverseContinue", "restartFrame", "goto")
    }
}
