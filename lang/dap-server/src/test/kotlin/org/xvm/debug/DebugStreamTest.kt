package org.xvm.debug

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.xvm.testing.LIVELOCK
import org.xvm.testing.awaitUntil
import org.xvm.testing.awaited
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import kotlin.time.Duration.Companion.milliseconds

/**
 * DAP's framing over a byte stream: a message goes whole, its `Content-Length` counting its bytes in UTF-8, and comes
 * back as it went, one after another; a reader takes other headers, and the header's name in any case; the end of
 * the input between two messages ends them, and a message that is cut off, or has no length, fails. Once the session's
 * output ends, a message being written goes out whole and none after it.
 */
class DebugStreamTest {
    @Test
    fun `messages go whole, one after another, with their length in bytes`() {
        val wire = ByteArrayOutputStream()
        val sender = DebugStream(InputStream.nullInputStream(), wire)
        val greeting = """{"seq":1,"type":"event","event":"output","body":{"output":"Grüße ✓"}}"""
        sender.write(greeting)
        sender.write("{}")

        val bytes = greeting.toByteArray(Charsets.UTF_8).size
        assertThat(bytes).isGreaterThan(greeting.length)
        assertThat(wire.toString(Charsets.UTF_8)).isEqualTo("Content-Length: $bytes\r\n\r\n${greeting}Content-Length: 2\r\n\r\n{}")
        assertThat(generateSequence(reader(wire.toByteArray())::read).toList()).containsExactly(greeting, "{}")
    }

    @Test
    fun `a reader takes other headers and any case, and fails a message that is cut off or has no length`() {
        val headers = "content-length: 2\r\nContent-Type: application/vscode-jsonrpc; charset=utf-8\r\n\r\n{}"
        assertThat(generateSequence(reader(headers.toByteArray())::read).toList()).containsExactly("{}")

        assertThatThrownBy { reader("Content-Length: 5\r\n\r\n{}".toByteArray()).read() }.isInstanceOf(EOFException::class.java)
        assertThatThrownBy { reader("Content-Length: 2\r\n".toByteArray()).read() }.isInstanceOf(EOFException::class.java)
        assertThatThrownBy { reader("Content-Type: text\r\n\r\n{}".toByteArray()).read() }
            .isInstanceOf(IOException::class.java)
            .hasMessageContaining("Content-Length")
    }

    @Test
    fun `once the output ends, a message being written goes out whole, and none after it`() {
        val held = HeldMessage()
        try {
            val ender = Thread.ofPlatform().start { held.stream.end(LIVELOCK) }
            awaitUntil("the end to wait for the message") { ender.state == Thread.State.TIMED_WAITING || !ender.isAlive }
            assertThat(ender.state).isEqualTo(Thread.State.TIMED_WAITING)
            assertThat(held.sent()).isEqualTo("Content-Length: 2\r\n\r\n")

            held.release.countDown()
            held.writer.awaited("the message to go out")
            ender.awaited("the output to end")
            held.stream.write("""{"late":true}""")
            assertThat(held.sent()).isEqualTo("Content-Length: 2\r\n\r\n{}")
        } finally {
            held.release.countDown()
        }
    }

    @Test
    fun `an end that gives up waiting for a message ends the output all the same`() {
        val held = HeldMessage()
        try {
            // the message cannot go out before the test lets it, so the end gives up waiting whatever the machine
            held.stream.end(1.milliseconds)
            held.release.countDown()
            held.writer.awaited("the message to go out")
            held.stream.write("""{"late":true}""")
            assertThat(held.sent()).isEqualTo("Content-Length: 2\r\n\r\n{}")
        } finally {
            held.release.countDown()
        }
    }

    /**
     * A message, `{}`, that a [writer] is sending on [stream], held between its header and its content until [release],
     * as a program's late event can be when the session ends.
     */
    private class HeldMessage {
        private val wire = ByteArrayOutputStream()
        private val inContent = CountDownLatch(1)
        val release = CountDownLatch(1)
        val stream =
            DebugStream(
                InputStream.nullInputStream(),
                object : OutputStream() {
                    private var writes = 0

                    override fun write(b: Int) = wire.write(b)

                    // the header and the content are a write each, as DebugStream.write sends them
                    override fun write(
                        b: ByteArray,
                        off: Int,
                        len: Int,
                    ) {
                        if (++writes == 2) {
                            inContent.countDown()
                            release.awaited("the test to let the content go")
                        }
                        wire.write(b, off, len)
                    }
                },
            )
        val writer: Thread = Thread.ofPlatform().start { stream.write("{}") }

        init {
            inContent.awaited("the header to be written")
        }

        fun sent(): String = wire.toString(Charsets.UTF_8)
    }

    private fun reader(wire: ByteArray) = DebugStream(ByteArrayInputStream(wire), OutputStream.nullOutputStream())
}
