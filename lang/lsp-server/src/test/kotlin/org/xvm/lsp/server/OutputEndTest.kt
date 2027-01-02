package org.xvm.lsp.server

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** Only the end of a long output is kept, in whole lines. */
class OutputEndTest {
    @Test
    fun `the end of a long output is kept from the start of a line, and a short one whole`() {
        val output = OutputEnd(limit = 20)
        output.write("åäö\n".toByteArray())
        assertThat(output.text()).isEqualTo("åäö\n")
        repeat(100) { output.write("line $it\n".toByteArray()) }
        assertThat(output.text()).endsWith("line 98\nline 99\n").matches("(line \\d+\n)+").hasSizeLessThanOrEqualTo(40)
    }
}
