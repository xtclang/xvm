package org.xvm.debug

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * DAP's framing over a byte stream: a message goes whole, its `Content-Length` counting its bytes in UTF-8, and comes
 * back as it went, one after another; a reader takes other headers, and the header's name in any case; the end of
 * the input between two messages ends them, and a message that is cut off, or has no length, fails.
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

    private fun reader(wire: ByteArray) = DebugStream(ByteArrayInputStream(wire), OutputStream.nullOutputStream())
}
