package org.xtclang.idea.dap

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.openapi.util.Key
import com.redhat.devtools.lsp4ij.dap.DAPDebugProcess
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.xvm.lsp.protocol.DebugMessageParams
import org.xvm.lsp.protocol.DebugSessionParams
import org.xvm.lsp.protocol.DebugSessionResponse
import org.xvm.lsp.protocol.TestEvent
import org.xvm.lsp.protocol.XtcServerProtocol
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The process LSP4IJ's DAP client debugs through, without an IDE: the framing it reads and writes, messages that wait
 * for the session, the exit code, and the ends of a session.
 */
class LanguageServerDebugProcessHandlerTest {
    @Test
    fun `framing counts UTF-8 bytes, and the decoder takes messages written in pieces or several at once`() {
        val first = """{"seq":1,"command":"evaluate","arguments":{"expression":"Grüße ✓"}}"""
        val second = """{"seq":2,"command":"threads"}"""
        assertThat(DapFrames.frame(first)).startsWith("Content-Length: ${first.toByteArray(Charsets.UTF_8).size}\r\n\r\n")

        val received = CopyOnWriteArrayList<String>()
        val decoder = DapFrames.Decoder(received::add)
        val bytes = (DapFrames.frame(first) + DapFrames.frame(second)).toByteArray(Charsets.UTF_8)
        // one byte at a time first, splitting the header and a multi-byte character, then the rest in one write
        val split = DapFrames.frame(first).toByteArray(Charsets.UTF_8).size - 3
        (0 until split).forEach { decoder.write(bytes, it, 1) }
        assertThat(received).isEmpty()
        decoder.write(bytes, split, bytes.size - split)
        assertThat(received).containsExactly(first, second)

        assertThatThrownBy { decoder.write("Content-Type: x\r\n\r\n".toByteArray(), 0, 19) }.isInstanceOf(IOException::class.java)
    }

    @Test
    fun `messages the client writes before the session exists wait for it, then go in order`() {
        val server = FakeServer()
        val handler = LanguageServerDebugProcessHandler(DebugSessions()) { CompletableFuture.completedFuture(server.proxy) }
        handler.startNotify()
        handler.write("""{"seq":1,"type":"request","command":"initialize"}""")
        handler.write("""{"seq":2,"type":"request","command":"launch"}""")
        assertThat(server.messages).isEmpty()

        server.started.complete(Unit)
        assertThat(server.messages.map { it.sessionId to it.message["seq"].asInt }).containsExactly("session-1" to 1, "session-1" to 2)
        handler.write("""{"seq":3,"type":"request","command":"configurationDone"}""")
        assertThat(server.messages.map { it.message["seq"].asInt }).containsExactly(1, 2, 3)
    }

    @Test
    fun `messages are framed output, the exited code LSP4IJ keeps is the exit code, and ending the process ends it`() {
        val sessions = DebugSessions()
        val server = FakeServer().apply { started.complete(Unit) }
        val handler = LanguageServerDebugProcessHandler(sessions) { CompletableFuture.completedFuture(server.proxy) }
        val events = Events(handler)
        handler.startNotify()

        val event = """{"seq":5,"type":"event","event":"exited","body":{"exitCode":42}}"""
        sessions.receive(DebugMessageParams("session-1", JsonParser.parseString(event).asJsonObject))
        assertThat(events.text(ProcessOutputTypes.STDOUT)).isEqualTo(DapFrames.frame(JsonParser.parseString(event).toString()))
        // as LSP4IJ's DAPDebugProcess does when it reads the exited event from the process's output
        handler.putUserData(DAPDebugProcess.PROGRAM_EXIT_CODE, 42)

        handler.destroyProcess()
        assertThat(server.ended).containsExactly("session-1")
        assertThat(events.exitCode).isEqualTo(42)
        // LSP4IJ writes its disconnect after the process ended, and the ended session takes no more messages
        handler.write("""{"seq":6,"type":"request","command":"disconnect"}""")
        assertThat(server.messages).isEmpty()
        // the session is gone: later messages go nowhere
        sessions.receive(DebugMessageParams("session-1", JsonObject()))
        assertThat(events.text(ProcessOutputTypes.STDOUT)).isEqualTo(DapFrames.frame(JsonParser.parseString(event).toString()))
    }

    @Test
    fun `the program's output and its tests' events go to their receivers, as a test run's Tests tab reads them`() {
        val sessions = DebugSessions()
        val server = FakeServer().apply { started.complete(Unit) }
        val output = StringBuffer()
        val tested = ConcurrentLinkedQueue<TestEvent>()
        val handler =
            LanguageServerDebugProcessHandler(sessions, output = { output.append(it) }, tested = { tested += it }) {
                CompletableFuture.completedFuture(server.proxy)
            }
        val events = Events(handler)
        handler.startNotify()

        val message = """{"seq":3,"type":"event","event":"output","body":{"category":"stdout","output":"inside a\n"}}"""
        sessions.receive(DebugMessageParams("session-1", JsonParser.parseString(message).asJsonObject))
        val test =
            """{"seq":4,"type":"event","event":"xtcTest",""" +
                """"body":{"event":"started","id":"M:void a()","parent":"M:","selector":"a","container":false}}"""
        sessions.receive(DebugMessageParams("session-1", JsonParser.parseString(test).asJsonObject))
        // a Gradle task's events come from its output, as the same event
        sessions.tested("session-1", TestEvent(TestEvent.FINISHED, id = "M:void a()", status = "passed"))
        val stopped = """{"seq":5,"type":"event","event":"stopped","body":{}}"""
        sessions.receive(DebugMessageParams("session-1", JsonParser.parseString(stopped).asJsonObject))
        assertThat(output.toString()).isEqualTo("inside a\n")
        assertThat(tested).containsExactly(
            TestEvent(TestEvent.STARTED, id = "M:void a()", parent = "M:", selector = "a", container = false),
            TestEvent(TestEvent.FINISHED, id = "M:void a()", status = "passed"),
        )
        // LSP4IJ reads every DAP message, and not the session's own event
        assertThat(events.text(ProcessOutputTypes.STDOUT)).contains("\"event\":\"output\"", "\"event\":\"stopped\"")
        assertThat(events.text(ProcessOutputTypes.STDOUT)).doesNotContain(DebugSessions.XTC_TEST)
        handler.destroyProcess()
    }

    @Test
    fun `a language server that stops ends the session's process with the reason`() {
        val sessions = DebugSessions()
        val server = FakeServer().apply { started.complete(Unit) }
        val handler = LanguageServerDebugProcessHandler(sessions) { CompletableFuture.completedFuture(server.proxy) }
        val events = Events(handler)
        handler.startNotify()

        sessions.endAll("The Ecstasy language server stopped")
        assertThat(events.text(ProcessOutputTypes.STDERR)).contains("The Ecstasy language server stopped")
        assertThat(events.exitCode).isEqualTo(1)
        assertThat(server.ended).isEmpty()
    }

    @Test
    fun `a session that cannot start ends the process with the reason`() {
        val handler =
            LanguageServerDebugProcessHandler(DebugSessions()) { CompletableFuture.failedFuture(IllegalStateException("no server")) }
        val events = Events(handler)
        handler.startNotify()

        assertThat(events.text(ProcessOutputTypes.STDERR)).contains("could not start a debug session: no server")
        assertThat(events.exitCode).isEqualTo(1)
    }

    private fun LanguageServerDebugProcessHandler.write(json: String) {
        processInput.write(DapFrames.frame(json).toByteArray(Charsets.UTF_8))
        processInput.flush()
    }

    /** Answers `xtc/debugStart` once [started] completes, and records the session's messages and its end. */
    private class FakeServer {
        val started = CompletableFuture<Unit>()
        val messages = CopyOnWriteArrayList<DebugMessageParams>()
        val ended = CopyOnWriteArrayList<String>()

        val proxy: XtcServerProtocol =
            Proxy.newProxyInstance(javaClass.classLoader, arrayOf(XtcServerProtocol::class.java)) { _, method, args ->
                when (method.name) {
                    "debugStart" -> started.thenApply { DebugSessionResponse("session-1") }
                    "debugMessage" -> messages += args[0] as DebugMessageParams
                    "debugEnd" -> ended += (args[0] as DebugSessionParams).sessionId
                    else -> throw UnsupportedOperationException(method.name)
                }.let { if (method.returnType == Void.TYPE) null else it }
            } as XtcServerProtocol
    }

    /** Records a process's output by type and its exit code. */
    private class Events(
        handler: LanguageServerDebugProcessHandler,
    ) : ProcessListener {
        private val texts = ConcurrentLinkedQueue<Pair<Key<*>, String>>()

        @Volatile
        var exitCode: Int? = null

        init {
            handler.addProcessListener(this)
        }

        fun text(type: Key<*>) = texts.filter { it.first == type }.joinToString("") { it.second }

        override fun onTextAvailable(
            event: ProcessEvent,
            outputType: Key<*>,
        ) {
            texts += outputType to event.text
        }

        override fun processTerminated(event: ProcessEvent) {
            exitCode = event.exitCode
        }
    }
}
