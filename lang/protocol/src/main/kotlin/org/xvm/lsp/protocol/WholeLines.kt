package org.xvm.lsp.protocol

/**
 * A program's output, which comes in pieces, in whole lines: [line] takes each, without its line end and in the order
 * they came, an empty one too. Pieces may come on several threads, one of which waits while [line] takes another's.
 */
class WholeLines(
    private val line: (String) -> Unit,
) {
    /** The output after its last line end, which waits for the rest of its line. */
    private val partial = StringBuilder()

    fun add(text: String) =
        synchronized(partial) {
            partial.append(text)
            val end = partial.lastIndexOf("\n") + 1
            val lines = partial.substring(0, end)
            partial.delete(0, end)
            lines.split('\n').dropLast(1).forEach(line)
        }

    /** The output after its last line end, once no more comes, which is empty if the output ended with its line. */
    fun rest(): String = synchronized(partial) { partial.toString().also { partial.setLength(0) } }
}
